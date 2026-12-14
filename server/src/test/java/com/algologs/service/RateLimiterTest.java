package com.algologs.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.algologs.config.AnalysisProperties;
import com.algologs.config.RateLimitConfig;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisConnectionException;
import java.time.Duration;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

/**
 * Behaviour without a reachable Redis (no Docker needed). The limits themselves are covered against a real Redis
 * in {@code RateLimiterRedisIntegrationTest}.
 */
class RateLimiterTest {

    static RateLimiter limiter(RateLimitBucketStore store, int perMinute, int perDay) {
        AnalysisProperties props = mock(AnalysisProperties.class);
        when(props.rateLimit()).thenReturn(new AnalysisProperties.RateLimit(perMinute, perDay, 1));
        return new RateLimiter(store, new RateLimitConfig().analysisRateLimit(props), props);
    }

    @Test
    void failsOpenWhenRedisCannotBeReached() {
        Supplier<RedisClient> unreachable = () -> {
            throw new RedisConnectionException("Unable to connect to localhost:6379");
        };
        RateLimiter limiter = limiter(new RateLimitBucketStore(unreachable), 1, 1);
        for (int i = 0; i < 5; i++) {
            assertThatCode(() -> limiter.consume("1.2.3.4")).doesNotThrowAnyException();
        }
    }

    @Test
    void failsOpenOnARefusedConnectionAndRetriesOnTheNextCall() {
        // Port 1 on loopback: nothing listens, so the connect is refused straight away.
        RedisClient client = RedisClient.create("redis://127.0.0.1:1");
        client.setDefaultTimeout(Duration.ofSeconds(2));
        int[] attempts = {0};
        try (RateLimitBucketStore store = new RateLimitBucketStore(() -> {
            attempts[0]++;
            return client;
        })) {
            RateLimiter limiter = limiter(store, 1, 1);
            assertThatCode(() -> limiter.consume("1.2.3.4")).doesNotThrowAnyException();
            assertThatCode(() -> limiter.consume(null)).doesNotThrowAnyException();
            assertThat(attempts[0]).isEqualTo(2); // a failed connect is not cached
        } finally {
            client.shutdown();
        }
    }
}
