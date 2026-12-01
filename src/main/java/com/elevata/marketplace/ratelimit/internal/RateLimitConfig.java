package com.elevata.marketplace.ratelimit.internal;

import com.elevata.marketplace.ratelimit.AuthenticatedIdentityResolver;
import io.github.bucket4j.distributed.ExpirationAfterWriteStrategy;
import io.github.bucket4j.distributed.proxy.ProxyManager;
import io.github.bucket4j.redis.lettuce.cas.LettuceBasedProxyManager;
import io.lettuce.core.RedisClient;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.codec.ByteArrayCodec;
import io.lettuce.core.codec.RedisCodec;
import io.lettuce.core.codec.StringCodec;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;

import java.time.Duration;
import java.util.Optional;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(RateLimitProperties.class)
class RateLimitConfig {

    /**
     * Reuses the Lettuce client Spring Boot already built from spring.data.redis.* (host, password,
     * SSL, database, timeout), instead of creating a second, differently configured client.
     */
    @Bean(destroyMethod = "close")
    StatefulRedisConnection<String, byte[]> rateLimitRedisConnection(
            LettuceConnectionFactory factory
    ) {
        if (!(factory.getRequiredNativeClient() instanceof RedisClient client)) {
            throw new IllegalStateException("Rate limit currently supports standalone sentinel Redis,"
                    + "not Redis Cluster");
        }
        return client.connect(RedisCodec.of(StringCodec.UTF8, ByteArrayCodec.INSTANCE));
    }

    @Bean
    ProxyManager<String> rateLimitProxyManager(StatefulRedisConnection<String,
                                               byte[]> connection) {
        return LettuceBasedProxyManager.builderFor(connection)
                .withExpirationStrategy(ExpirationAfterWriteStrategy
                        .basedOnTimeForRefillingBucketUpToMax(Duration.ofMinutes(5)))
                .build();
    }

    @Bean
    RateLimitService rateLimitService(ProxyManager<String> rateLimitProxyManager) {
        return new RateLimitService(rateLimitProxyManager);
    }

    @Bean
    FilterRegistrationBean<RateLimitFilter> rateLimitFilterRegistration(
            RateLimitProperties props,
            RateLimitService service,
            ObjectProvider<AuthenticatedIdentityResolver> resolver
    ) {
        // no resolver => IP-only
        AuthenticatedIdentityResolver identityResolver = resolver
                .getIfAvailable(() -> request -> Optional.empty());

        var registration = new FilterRegistrationBean<>(new RateLimitFilter(props,
                service,
                identityResolver));
        registration.addUrlPatterns("/*");
        // Spring Security's chain is registered at order -100. -99 puts this filter right after it, still
        // inside its scope, so the SecurityContext set by JwtAuthenticationFilter is populated.
        registration.setOrder(-99);
        registration.setName("rateLimitFilter");
        return registration;
    }
}
