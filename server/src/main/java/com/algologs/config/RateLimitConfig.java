package com.algologs.config;

import com.algologs.service.RateLimitBucketStore;
import io.lettuce.core.RedisClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;

/** The Redis store that holds the rate-limit buckets; the limits are in {@code RateLimiter}. */
@Configuration(proxyBeanMethods = false)
public class RateLimitConfig {

    /** Reuses the Lettuce client Spring Boot built from {@code spring.data.redis.*}. */
    @Bean(destroyMethod = "close")
    public RateLimitBucketStore rateLimitBucketStore(LettuceConnectionFactory redisConnectionFactory) {
        return new RateLimitBucketStore(() -> {
            if (redisConnectionFactory.getRequiredNativeClient() instanceof RedisClient client) {
                return client;
            }
            throw new IllegalStateException("Rate limiting supports a standalone Redis only, not Redis Cluster");
        });
    }
}
