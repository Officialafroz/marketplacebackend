package com.elevata.marketplace.ratelimit.internal;

import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.BucketConfiguration;
import io.github.bucket4j.ConsumptionProbe;
import io.github.bucket4j.TokensInheritanceStrategy;
import io.github.bucket4j.distributed.proxy.ProxyManager;

/**
    Thin wrapper over Bucket4j. Throws (unchecked) if Redis is unreachable; the caller decides
    whether to fail open or closed.
 */
class RateLimitService {

    record Decision(boolean allowed, long remaining, long retryAfterSeconds) {
    }
    private final ProxyManager<String> proxyManager;

    /**
     *   A bucket's configuration is stored in Redis when the bucket is first created, so changing a
     *   limit in yaml would otherwise be ignored until the key expires. With implicit replacement and a
     *   version that grows with each application start, the newest process' configuration wins and
     *   existing buckets keep their tokens proportionally.
     */
    private final long configVersion = System.currentTimeMillis();

    RateLimitService(ProxyManager<String> proxyManager) {
        this.proxyManager = proxyManager;
    }

    Decision tryConsume(String key, RateLimitProperties.Policy policy) {
        BucketConfiguration configuration = BucketConfiguration.builder()
                .addLimit(Bandwidth.builder()
                        .capacity(policy.capacity())
                        .refillGreedy(policy.refillTokens(), policy.refillPeriod())
                        .build())
                .build();

        ConsumptionProbe probe = proxyManager.builder()
                .withImplicitConfigurationReplacement(configVersion,
                        TokensInheritanceStrategy.PROPORTIONALLY)
                .build(key, () -> configuration)
                .tryConsumeAndReturnRemaining(1);

        long retryAfter = probe.isConsumed() ? 0
                : Math.max(1, (probe.getNanosToWaitForRefill()
                    + 999_999_999L) / 1_000_000_000L);
        return new Decision(probe.isConsumed(), probe.getRemainingTokens(), retryAfter);
    }
}
