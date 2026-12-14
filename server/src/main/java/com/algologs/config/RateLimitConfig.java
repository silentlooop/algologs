package com.algologs.config;

import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.BucketConfiguration;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Bucket4j limits for {@code POST /api/analyses}: {@code per-minute} and {@code per-day} per client IP. */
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
}
