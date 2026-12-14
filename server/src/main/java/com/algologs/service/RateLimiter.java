package com.algologs.service;

import com.algologs.config.AnalysisProperties;
import com.algologs.exception.RateLimitExceededException;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.BucketConfiguration;
import io.github.bucket4j.ConsumptionProbe;
import io.github.bucket4j.local.LocalBucketBuilder;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Component;

/**
 * In-memory per-IP rate limiting with Bucket4j (one bucket per client IP holding both the per-minute and
 * per-day limits). Buckets live in a bounded LRU map; evicting an idle IP simply resets its limits. Limits are
 * per instance, which is fine for the single-instance deployment.
 */
@Component
public class RateLimiter {

    static final int MAX_TRACKED_IPS = 100_000;

    private final BucketConfiguration configuration;
    private final String limitDescription;
    private final Map<String, Bucket> buckets = Collections.synchronizedMap(
            new LinkedHashMap<>(1024, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Bucket> eldest) {
                    return size() > MAX_TRACKED_IPS;
                }
            });

    public RateLimiter(BucketConfiguration analysisRateLimit, AnalysisProperties properties) {
        this.configuration = analysisRateLimit;
        this.limitDescription = "at most %d analyses per minute and %d per day"
                .formatted(properties.rateLimit().perMinute(), properties.rateLimit().perDay());
    }

    /**
     * Takes one token for {@code clientIp}.
     *
     * @throws RateLimitExceededException when either limit is exhausted
     */
    public void consume(String clientIp) {
        Bucket bucket = buckets.computeIfAbsent(clientIp == null ? "unknown" : clientIp, ip -> newBucket());
        ConsumptionProbe probe = bucket.tryConsumeAndReturnRemaining(1);
        if (!probe.isConsumed()) {
            long retryAfter = Math.max(1, TimeUnit.NANOSECONDS.toSeconds(probe.getNanosToWaitForRefill() + 999_999_999L));
            throw new RateLimitExceededException(
                    "Rate limit exceeded: " + limitDescription + ". Try again in " + retryAfter + " s.", retryAfter);
        }
    }

    private Bucket newBucket() {
        LocalBucketBuilder builder = Bucket.builder();
        for (var bandwidth : configuration.getBandwidths()) {
            builder.addLimit(bandwidth);
        }
        return builder.build();
    }
}
