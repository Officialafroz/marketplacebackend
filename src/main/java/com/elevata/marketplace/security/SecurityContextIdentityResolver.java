package com.elevata.marketplace.security;

import com.elevata.marketplace.ratelimit.AuthenticatedIdentityResolver;
import com.elevata.marketplace.security.internal.CustomUserDetails;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * Tells the ratelimit module who the caller is. Mirrors CurrentUser, but never throws:
 * anonymous callers (including Spring's AnonymousAuthenticationToken) yield an empty Optional.
 * <p>
 * Adjust the package/import of CustomUserDetails to wherever it lives in your security module.
 */
@Component
class SecurityContextIdentityResolver implements AuthenticatedIdentityResolver {
    @Override
    public Optional<String> resolve(HttpServletRequest request) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.isAuthenticated()
                && auth.getPrincipal() instanceof CustomUserDetails details
        ) {
            return Optional.of(String.valueOf(details.getAppUserId()));
        }
        return Optional.empty();
    }
}
