package com.algologs.service;

import com.algologs.config.AnalysisProperties;
import com.algologs.exception.RateLimitExceededException;
import io.github.bucket4j.BucketConfiguration;
import io.github.bucket4j.ConsumptionProbe;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Per-IP rate limiting with Bucket4j token buckets stored in Redis (one bucket per client IP under
 * {@code algologs:ratelimit:<ip>}, holding both the per-minute and per-day limits). Limits survive restarts and
 * are shared by all server instances; idle keys expire once their bucket would be full again.
 *
 * <p><b>Redis unavailable:</b> the check fails open: the request is allowed and a WARN is logged. Submissions need
 * Redis for the job queue anyway, so a Redis outage already stops them further along; failing closed would only
 * turn that 503 into a misleading 429.
 */
@Component
public class RateLimiter {

    public static final String KEY_PREFIX = "algologs:ratelimit:";

    private static final Logger log = LoggerFactory.getLogger(RateLimiter.class);

    private final RateLimitBucketStore store;
    private final BucketConfiguration configuration;
    private final String limitDescription;

    public RateLimiter(RateLimitBucketStore store, BucketConfiguration analysisRateLimit, AnalysisProperties properties) {
        this.store = store;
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
        String ip = clientIp == null ? "unknown" : clientIp;
        ConsumptionProbe probe;
        try {
            probe = store.proxyManager()
                    .getProxy(KEY_PREFIX + ip, () -> configuration)
                    .tryConsumeAndReturnRemaining(1);
        } catch (RuntimeException e) {
            log.warn("Rate limit check skipped for {}: Redis unavailable ({}); allowing the request", ip, e.toString());
            return;
        }
        if (!probe.isConsumed()) {
            long retryAfter = Math.max(1, TimeUnit.NANOSECONDS.toSeconds(probe.getNanosToWaitForRefill() + 999_999_999L));
            throw new RateLimitExceededException(
                    "Rate limit exceeded: " + limitDescription + ". Try again in " + retryAfter + " s.", retryAfter);
        }
    }
}
