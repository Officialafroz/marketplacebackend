package com.elevata.marketplace.ratelimit;

import jakarta.servlet.http.HttpServletRequest;

import java.util.Optional;

/**
 * Public extension point of the {@code ratelimit} module.
 * <p>
 * The module itself knows nothing about JWTs, users or roles. Whoever owns authentication
 * (today the {@code security} module) supplies an implementation that returns a stable,
 * opaque identifier of the authenticated caller, or an empty Optional for anonymous callers.
 * Anonymous callers are rate limited by client IP instead.
 * <p>
 * If the module is later extracted into a microservice, only this implementation needs to change
 * (e.g. read a user id forwarded by an API gateway).
 */
@FunctionalInterface
public interface AuthenticatedIdentityResolver {
    Optional<String> resolve(HttpServletRequest request);
}
