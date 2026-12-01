package com.elevata.marketplace.ratelimit.internal;

import com.elevata.marketplace.commons.ErrorResponse;
import com.elevata.marketplace.ratelimit.AuthenticatedIdentityResolver;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.server.PathContainer;
import org.springframework.http.server.RequestPath;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ServletRequestPathUtils;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Runs inside the Spring Security filter chain's scope (registered with an order just after it), so the
 * SecurityContext populated by JwtAuthenticationFilter is already available.
 * <ul>
 *   <li>authenticated caller: bucket per user id</li>
 *   <li>anonymous caller: bucket per client IP</li>
 *   <li>plus, optionally, the first matching path rule (stricter limit for e.g. /auth/**)</li>
 * </ul>
 * Not a Spring bean on purpose: it is created and registered once in {@link RateLimitConfig}.
 */
final class RateLimitFilter extends OncePerRequestFilter {
    private static final Logger log = LoggerFactory.getLogger(RateLimitFilter.class);

    private record CompiledRule(RateLimitProperties.Rule rule, PathPattern pattern) {
    }
    private record Check(String scope, String key, RateLimitProperties.Policy policy) {
    }

    private final RateLimitService service;
    private final RateLimitProperties props;
    private final AuthenticatedIdentityResolver identityResolver;
    private final List<PathPattern> excluded;
    private final List<CompiledRule> rules;

    RateLimitFilter(RateLimitProperties props, RateLimitService service, AuthenticatedIdentityResolver identityResolver) {
        this.props = props;
        this.service = service;
        this.identityResolver = identityResolver;
        PathPatternParser parser = PathPatternParser.defaultInstance;
        this.excluded = props.excludedPaths().stream()
                .map(parser::parse)
                .toList();
        this.rules = props.rules().stream()
                .map(rule -> new CompiledRule(rule, parser.parse(rule.pattern())))
                .toList();
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        if (!props.enabled() || "OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return true;    // CORS preflight carries no credentials and must not consume tokens
        }

        PathContainer path = pathOf(request);
        return excluded.stream().anyMatch(pathPattern -> pathPattern.matches(path));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain chain
    ) throws ServletException, IOException {

        Optional<String> userId = resolveUser(request);
        boolean authenticated = userId.isPresent();
        String identity = authenticated ? "user:" + userId.get()
                : "ip:" + ClientIp.of(request);
        String tier = authenticated ? "authenticated" : "anonymous";

        List<Check> checks = new ArrayList<>(2);
        checks.add(new Check("tier:" + tier, key("tier:" + tier, identity),
                authenticated ? props.authenticated() : props.anonymous()));

        matchingRule(request, authenticated).ifPresent(rule ->
                checks.add(new Check("rule:" + rule.name(),
                        key("rule:" + rule.name(), identity),
                        rule.limit())));

        long minRemaining = Long.MAX_VALUE;
        for (Check check : checks) {
            RateLimitService.Decision decision;
            try {
                decision = service.tryConsume(check.key(), check.policy());
            } catch (RuntimeException e) {
                log.warn("Rate limiter backend unavailable for {} (failedClosed:{}): {}",
                        check.scope(), check.policy().failClosed(), e.toString());
                if (check.policy().failClosed()) {
                    reject(response,
                            HttpServletResponse.SC_SERVICE_UNAVAILABLE,
                            "Service temporarily unavailable. Please try again shortly.",
                            null);
                    return;
                }
                continue;   //fail open
            }
            if (!decision.allowed()) {
                log.debug("Rate limit exceeded for {}", check.scope());
                reject(response,
                        429,
                        "Too many requests. Please try again later.",
                        decision.retryAfterSeconds());
                return;
            }

            minRemaining = Math.min(minRemaining, decision.remaining());
        }

        if (minRemaining != Long.MAX_VALUE) {
            response.setHeader("X-RateLimit-Remaining", String.valueOf(minRemaining));
        }

        chain.doFilter(request, response);
    }

    private Optional<RateLimitProperties.Rule> matchingRule(HttpServletRequest request,
                                                            boolean authenticated
    ) {
        PathContainer path = pathOf(request);
        return rules.stream()
                .filter(c -> c.rule().matchesTier(authenticated))
                .filter(c -> c.rule().matchesMethod(request.getMethod()))
                .filter(c -> c.pattern().matches(path))
                .map(CompiledRule::rule)
                .findFirst();
    }

    private String key(String scope, String identity) {
        return "rate-limit:" + props.serviceName() + ":" + scope + ":" + identity;
    }

    private PathContainer pathOf(HttpServletRequest request) {
        RequestPath requestPath = ServletRequestPathUtils.hasParsedRequestPath(request)
                ? ServletRequestPathUtils.getParsedRequestPath(request)
                : ServletRequestPathUtils.parseAndCache(request);
        return requestPath.pathWithinApplication();
    }

    private Optional<String> resolveUser(HttpServletRequest request) {
        try {
            return identityResolver.resolve(request);
        } catch (RuntimeException e) {
            return Optional.empty();    // treat as anonymous rather than failing the request
        }
    }

    /**
     * The filter runs before MVC, so @RestControllerAdvice cannot handle this. The JSON mirrors
     * commons.ErrorResponse (message, timestamp); messages are constants, so no escaping is needed.
     */
    private static void reject(HttpServletResponse response,
                               int status,
                               String message,
                               Long retryAfterSeconds
    ) throws IOException {
        ErrorResponse error = new ErrorResponse(message, LocalDateTime.now());
        response.setStatus(status);
        if (retryAfterSeconds != null) {
            response.setHeader("Retry-After", String.valueOf(retryAfterSeconds));
        }
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(
                "{\"message\":\"" + error.message() + "\",\"timestamp\":\""
                        + error.timestamp() + "\"}");
    }
}
