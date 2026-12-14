package com.algologs.config;

import com.algologs.service.RateLimitBucketStore;
import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.BucketConfiguration;
import io.lettuce.core.RedisClient;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;

/**
 * Bucket4j limits for {@code POST /api/analyses} ({@code per-minute} and {@code per-day} per client IP) and the
 * Redis store that holds the buckets.
 */
@Configuration(proxyBeanMethods = false)
public class RateLimitConfig {

    @Bean
    public BucketConfiguration analysisRateLimit(AnalysisProperties properties) {
        var limits = properties.rateLimit();
        return BucketConfiguration.builder()
                .addLimit(Bandwidth.builder()
                        .capacity(limits.perMinute())
                        .refillGreedy(limits.perMinute(), Duration.ofMinutes(1))
                        .id("per-minute")
                        .build())
                .addLimit(Bandwidth.builder()
                        .capacity(limits.perDay())
                        .refillGreedy(limits.perDay(), Duration.ofDays(1))
                        .id("per-day")
                        .build())
                .build();
    }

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
