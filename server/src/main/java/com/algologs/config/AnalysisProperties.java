package com.algologs.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * All analysis tunables, bound from the {@code algologs.*} section of {@code application.yml}.
 * Values there are the defaults from the spec's Limits table; each can be overridden by env var
 * using Spring's relaxed binding (e.g. {@code ALGOLOGS_QUEUE_MAXLENGTH=500}).
 */
@Validated
@ConfigurationProperties(prefix = "algologs")
public record AnalysisProperties(
        @NotNull @Valid Code code,
        @NotNull @Valid Compile compile,
        @NotNull @Valid Measurement measurement,
        @NotNull @Valid Job job,
        @NotNull @Valid ChildJvm childJvm,
        @NotNull @Valid Llm llm,
        @NotNull @Valid RateLimit rateLimit,
        @NotNull @Valid Queue queue,
        @NotNull @Valid Worker worker,
        @NotNull @Valid StuckJobRecovery stuckJobRecovery,
        @NotNull @Valid ResultCache resultCache,
        @NotNull @Valid Cors cors) {

    /** Max submitted code size (20 KB). */
    public record Code(@Positive int maxSizeBytes) {}

    /** {@code javac} timeout (15 s). */
    public record Compile(@NotNull Duration timeout) {}

    /** Adaptive size ladder and per-size procedure. */
    public record Measurement(
            /* Stop growing n for a shape once the median run time exceeds this (300 ms). */
            @NotNull Duration maxRunTimePerSize,
            /* First n of the ladder (16); doubled each step. */
            @Positive int startN,
            /* Last n of the ladder (131,072). */
            @Positive int maxN,
            /* Minimum number of sizes needed to classify a shape (5). */
            @Positive int minSizes,
            /* Untimed JIT warm-up calls per size (3). */
            @PositiveOrZero int warmupRuns,
            /* Timed runs per size; the median is recorded (5). */
            @Positive int timedRuns,
            /* Calls faster than this are auto-batched until the batch reaches it (2 ms). */
            @NotNull Duration batchMinTime,
            /* Sizes measured faster than this are ignored by the classifier (0.05 ms). */
            @NotNull Duration classifyMinTime,
            /* Memory below this at every size classifies as O(1) (1 KB). */
            @PositiveOrZero long flatMemoryBytes,
            /* Below this classifier confidence the simpler class wins and the result is uncertain (0.15). */
            @DecimalMin("0.0") @DecimalMax("1.0") double uncertainConfidence) {}

    /** Total job budget; the child JVM is hard-killed after it (90 s). */
    public record Job(@NotNull Duration budget) {}

    /** Child JVM limits: heap 256 MB, stack 16 MB. */
    public record ChildJvm(@Positive int heapMb, @Positive int stackMb) {}

    /** LLM call settings (timeout 20 s, temperature 0.1). The API key comes from the environment. */
    public record Llm(
            @NotNull Duration timeout,
            @DecimalMin("0.0") @DecimalMax("2.0") double temperature,
            @NotBlank String model,
            String apiKey) {}

    /**
     * Token buckets for submitting analyses, then HTTP 429. Signed-in users are limited per user, others per
     * client cookie, and every request also per IP. {@code trustedProxyHops} is the number of reverse proxies in
     * front of the app (1 on Railway) whose {@code X-Forwarded-For} entries are trusted; 0 ignores the header.
     */
    public record RateLimit(
            @Positive int userPerMinute,
            @Positive int userPerDay,
            @Positive int anonPerMinute,
            @Positive int anonPerDay,
            @Positive int ipPerMinute,
            @PositiveOrZero int trustedProxyHops) {}

    /** Redis job queue: max 200 queued jobs, then HTTP 503. */
    public record Queue(@NotBlank String key, @Positive int maxLength) {}

    /**
     * Background analysis workers: {@code concurrency} loops (1, so measurements don't compete for CPU).
     * {@code enabled = false} starts neither the workers nor stuck-job recovery (e.g. API-only tests).
     */
    public record Worker(boolean enabled, @Positive int concurrency) {}

    /** Every 2 min, reset RUNNING jobs older than 3 min to QUEUED; FAILED after 2 retries. */
    public record StuckJobRecovery(
            @NotNull Duration interval, @NotNull Duration staleAfter, @PositiveOrZero int maxRetries) {}

    /** Reuse a DONE analysis with the same code hash for 7 days. */
    public record ResultCache(@NotNull Duration ttl) {}

    /** Allowed CORS origins (Vercel frontend + localhost for dev). */
    public record Cors(@NotEmpty List<String> allowedOrigins) {}
}
