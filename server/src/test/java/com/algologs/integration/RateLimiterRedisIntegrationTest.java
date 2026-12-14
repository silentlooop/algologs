package com.algologs.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.algologs.config.AnalysisProperties;
import com.algologs.config.RateLimitConfig;
import com.algologs.exception.RateLimitExceededException;
import com.algologs.service.RateLimitBucketStore;
import com.algologs.service.RateLimiter;
import com.redis.testcontainers.RedisContainer;
import io.lettuce.core.RedisClient;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.sync.RedisCommands;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

/**
 * {@link RateLimiter} on Redis-backed Bucket4j buckets against a real Redis. Each "instance" is its own
 * {@link RedisClient} + {@link RateLimitBucketStore}, like two server processes sharing one Redis.
 */
@Testcontainers(disabledWithoutDocker = true)
class RateLimiterRedisIntegrationTest {

    @Container
    static final RedisContainer REDIS = new RedisContainer(DockerImageName.parse("redis:7-alpine"));

    private final List<RedisClient> clients = new ArrayList<>();
    private final List<RateLimitBucketStore> stores = new ArrayList<>();
    private RedisCommands<String, String> redis;

    @BeforeEach
    void setUp() {
        StatefulRedisConnection<String, String> connection = newClient(REDIS).connect();
        redis = connection.sync();
        redis.flushall();
    }

    @AfterEach
    void tearDown() {
        stores.forEach(RateLimitBucketStore::close);
        clients.forEach(RedisClient::shutdown);
    }

    @Test
    void sixthRequestWithinAMinuteIsRejectedWithRetryAfter() {
        RateLimiter limiter = newInstance(5, 50);
        for (int i = 0; i < 5; i++) {
            limiter.consume("1.2.3.4");
        }
        assertThatThrownBy(() -> limiter.consume("1.2.3.4"))
                .isInstanceOfSatisfying(RateLimitExceededException.class, e -> {
                    assertThat(e.getRetryAfterSeconds()).isBetween(1L, 60L);
                    assertThat(e.getMessage()).contains("5 analyses per minute and 50 per day");
                });
    }

    @Test
    void twoInstancesShareTheSameBuckets() {
        RateLimiter first = newInstance(5, 50);
        RateLimiter second = newInstance(5, 50);
        for (int i = 0; i < 3; i++) {
            first.consume("1.2.3.4");
        }
        second.consume("1.2.3.4");
        second.consume("1.2.3.4");

        assertThatThrownBy(() -> first.consume("1.2.3.4")).isInstanceOf(RateLimitExceededException.class);
        assertThatThrownBy(() -> second.consume("1.2.3.4")).isInstanceOf(RateLimitExceededException.class);
    }

    @Test
    void limitsSurviveARestart() {
        RateLimiter before = newInstance(2, 50);
        before.consume("1.2.3.4");
        before.consume("1.2.3.4");
        stores.forEach(RateLimitBucketStore::close); // "shut down" the first instance

        RateLimiter after = newInstance(2, 50);
        assertThatThrownBy(() -> after.consume("1.2.3.4")).isInstanceOf(RateLimitExceededException.class);
    }

    @Test
    void differentIpsAreIndependent() {
        RateLimiter limiter = newInstance(1, 50);
        limiter.consume("1.1.1.1");
        assertThatCode(() -> limiter.consume("2.2.2.2")).doesNotThrowAnyException();
        assertThatCode(() -> limiter.consume("2001:db8::1")).doesNotThrowAnyException();
        assertThatThrownBy(() -> limiter.consume("1.1.1.1")).isInstanceOf(RateLimitExceededException.class);
    }

    @Test
    void dailyLimitAppliesEvenWhenMinuteLimitHasRoom() {
        RateLimiter limiter = newInstance(100, 3);
        for (int i = 0; i < 3; i++) {
            limiter.consume("1.1.1.1");
        }
        assertThatThrownBy(() -> limiter.consume("1.1.1.1"))
                .isInstanceOfSatisfying(RateLimitExceededException.class, e ->
                        assertThat(e.getRetryAfterSeconds()).isGreaterThan(60));
    }

    @Test
    void bucketKeysAreNamespacedAndExpire() {
        RateLimiter limiter = newInstance(5, 50);
        limiter.consume("1.2.3.4");

        assertThat(redis.keys("*")).containsExactly("algologs:ratelimit:1.2.3.4");
        long ttl = redis.pttl("algologs:ratelimit:1.2.3.4");
        // One of 50 daily tokens refills in ~28.8 min; the key lives that long plus a few seconds, never forever.
        assertThat(ttl).isPositive().isLessThanOrEqualTo(Duration.ofDays(1).plusMinutes(1).toMillis());
    }

    @Test
    void failsOpenWhenRedisGoesAwayAfterConnecting() {
        try (RedisContainer doomed = new RedisContainer(DockerImageName.parse("redis:7-alpine"))) {
            doomed.start();
            RateLimiter limiter = newInstance(newClient(doomed), 1, 50);
            limiter.consume("1.2.3.4");
            assertThatThrownBy(() -> limiter.consume("1.2.3.4")).isInstanceOf(RateLimitExceededException.class);

            doomed.stop();
            long start = System.nanoTime();
            assertThatCode(() -> limiter.consume("1.2.3.4")).doesNotThrowAnyException();
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(10));
        }
    }

    private RedisClient newClient(RedisContainer container) {
        RedisClient client = RedisClient.create(container.getRedisURI());
        clients.add(client);
        return client;
    }

    private RateLimiter newInstance(int perMinute, int perDay) {
        return newInstance(newClient(REDIS), perMinute, perDay);
    }

    private RateLimiter newInstance(RedisClient client, int perMinute, int perDay) {
        AnalysisProperties props = mock(AnalysisProperties.class);
        when(props.rateLimit()).thenReturn(new AnalysisProperties.RateLimit(perMinute, perDay, 1));
        RateLimitBucketStore store = new RateLimitBucketStore(() -> client);
        stores.add(store);
        return new RateLimiter(store, new RateLimitConfig().analysisRateLimit(props), props);
    }
}
