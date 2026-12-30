package com.algologs.service;

import com.algologs.config.AnalysisProperties;
import com.algologs.exception.RateLimitExceededException;
import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.BucketConfiguration;
import io.github.bucket4j.ConsumptionProbe;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Rate limiting with Bucket4j token buckets stored in Redis. A submission needs a token from the person's
 * bucket ({@code rl:user:<id>} when signed in, else {@code rl:client:<cookie>}) and from the IP's
 * ({@code rl:ip:<ip>}). Limits survive restarts and are shared by all server instances.
 *
 * <p><b>Redis unavailable:</b> the check fails open: the request is allowed and a WARN is logged. Submissions need
 * Redis for the job queue anyway, so a Redis outage already stops them further along; failing closed would only
 * turn that 503 into a misleading 429.
 */
@Component
public class RateLimiter {

    public static final String USER_PREFIX = "rl:user:";
    public static final String CLIENT_PREFIX = "rl:client:";
    public static final String IP_PREFIX = "rl:ip:";

    private static final Logger log = LoggerFactory.getLogger(RateLimiter.class);

    private final RateLimitBucketStore store;
    private final BucketConfiguration user;
    private final BucketConfiguration anonymous;
    private final BucketConfiguration ip;

    public RateLimiter(RateLimitBucketStore store, AnalysisProperties properties) {
        this.store = store;
        var limits = properties.rateLimit();
        this.user = buckets(limits.userPerMinute(), limits.userPerDay());
        this.anonymous = buckets(limits.anonPerMinute(), limits.anonPerDay());
        this.ip = BucketConfiguration.builder()
                .addLimit(limit(limits.ipPerMinute(), Duration.ofMinutes(1), "per-minute"))
                .build();
    }

    /**
     * Takes one token for the person ({@code userId}, or {@code clientId} when null) and one for the IP.
     *
     * @return the submissions the person has left, or -1 if Redis is unavailable
     * @throws RateLimitExceededException when a limit is exhausted
     */
    public long consume(Long userId, String clientId, String clientIp) {
        try {
            long remaining = userId != null
                    ? take(USER_PREFIX + userId, user)
                    : take(CLIENT_PREFIX + clientId, anonymous);
            take(IP_PREFIX + clientIp, ip);
            return remaining;
        } catch (RateLimitExceededException e) {
            throw e;
        } catch (RuntimeException e) {
            log.warn("Rate limit check skipped for {}: Redis unavailable ({}); allowing the request",
                    clientIp, e.toString());
            return -1;
        }
    }

    private long take(String key, BucketConfiguration configuration) {
        ConsumptionProbe probe = store.proxyManager()
                .getProxy(key, () -> configuration)
                .tryConsumeAndReturnRemaining(1);
        if (!probe.isConsumed()) {
            long retryAfter = Math.max(1, TimeUnit.NANOSECONDS.toSeconds(probe.getNanosToWaitForRefill() + 999_999_999L));
            throw new RateLimitExceededException(
                    "Rate limit exceeded. Try again in " + retryAfter + " s.", retryAfter);
        }
        return probe.getRemainingTokens();
    }

    private static BucketConfiguration buckets(int perMinute, int perDay) {
        return BucketConfiguration.builder()
                .addLimit(limit(perMinute, Duration.ofMinutes(1), "per-minute"))
                .addLimit(limit(perDay, Duration.ofDays(1), "per-day"))
                .build();
    }

    private static Bandwidth limit(int capacity, Duration period, String id) {
        return Bandwidth.builder().capacity(capacity).refillGreedy(capacity, period).id(id).build();
    }
}
