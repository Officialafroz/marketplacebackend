package com.elevata.marketplace.ratelimit.internal;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;
import java.util.List;
import java.util.Locale;

/**
 *   Every value has a safe default, so the module works with zero configuration.
 *   Note: if you define {@code app.rate-limit.rules} in yaml it REPLACES the default rule list.
 */
@ConfigurationProperties(prefix = "app.rate-limit")
record RateLimitProperties(
        @DefaultValue("true") boolean enabled,
        @DefaultValue("marketplace") String serviceName,
        List<String> excludedPaths,
        Policy anonymous,
        Policy authenticated,
        List<Rule> rules
) {
    RateLimitProperties {
        excludedPaths = excludedPaths == null ? List.of("/actuator/**")
                : List.copyOf(excludedPaths);
        anonymous = anonymous == null ? new Policy(60, 0, null, false)
                : anonymous;
        authenticated = authenticated == null ? new Policy(100, 0, null, false)
                : authenticated;
        rules = rules == null ? List.of(defaultAuthRule()) : List.copyOf(rules);
    }

    private static Rule defaultAuthRule() {
        // OTP e-mails cost money and are the main brute-force target: strict, and fail closed.
        return new Rule("auth",
                "/auth/**",
                List.of(),
                AppliesTo.ALL,
                new Policy(20, 0, null, true));
    }

    /**
     *   Token bucket: {@code capacity} = max burst, refilled greedily at
     *   {@code refillTokens} per {@code refillPeriod}.
     */
    record Policy(long capacity, long refillTokens, Duration refillPeriod, boolean failClosed) {
        Policy {
            if (capacity <= 0) {
                throw new IllegalArgumentException("rate limit capacity must be > 0");
            }
            if (refillTokens <= 0) refillTokens = capacity;
            if (refillPeriod == null) refillPeriod = Duration.ofMinutes(1);
            if (refillPeriod.isZero() || refillPeriod.isNegative()) {
                throw new IllegalArgumentException("rate-limit refill period must be positive");
            }
        }
    }

    enum AppliesTo{
        ALL, ANONYMOUS, AUTHENTICATED
    }

    // A stricter, path-specific limit applied in addition to the tier limit. First match wins.
    record Rule(String name, String pattern, List<String> methods,
                AppliesTo appliesTo, Policy limit
    ) {
        Rule {
            if (name == null || name.isBlank()) {
                throw new IllegalArgumentException("rate-limit rule needs a name");
            }
            if (pattern == null || pattern.isBlank()) {
                throw new IllegalArgumentException("rate-limit rule'" + name
                        + "' needs a pattern");
            }
            if (limit == null) {
                throw new IllegalArgumentException("rate-limit rule'"
                        + name + "' needs a limit");
            }
            methods = methods == null ? List.of()
                    : methods.stream().map(method -> method
                        .toUpperCase(Locale.ROOT)).toList();
            appliesTo = appliesTo == null ? AppliesTo.ALL : appliesTo;
        }

        boolean matchesTier(boolean authenticated) {
            return switch (appliesTo) {
                case ALL -> true;
                case ANONYMOUS -> !authenticated;
                case AUTHENTICATED -> authenticated;
            };
        }

        boolean matchesMethod(String method) {
            return methods.isEmpty() || methods.contains(method.toUpperCase(Locale.ROOT));
        }
    }
}
