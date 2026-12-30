package com.algologs.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.algologs.config.AnalysisProperties;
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
    void anonymousClientsAreLimitedPerCookie() {
        RateLimiter limiter = newInstance(20, 3, 60);
        for (int i = 0; i < 3; i++) {
            limiter.consume(null, "a", "1.1.1.1");
        }
        assertThatThrownBy(() -> limiter.consume(null, "a", "1.1.1.1"))
                .isInstanceOfSatisfying(RateLimitExceededException.class,
                        e -> assertThat(e.getRetryAfterSeconds()).isBetween(1L, 60L));
        assertThatCode(() -> limiter.consume(null, "b", "1.1.1.1")).doesNotThrowAnyException();
    }

    @Test
    void aUserSharesOneBucketAcrossIpsAndInstances() {
        RateLimiter first = newInstance(3, 1, 60);
        RateLimiter second = newInstance(3, 1, 60);
        first.consume(7L, null, "1.1.1.1");
        second.consume(7L, null, "2.2.2.2");
        assertThat(first.consume(7L, null, "3.3.3.3")).isZero();

        assertThatThrownBy(() -> second.consume(7L, null, "4.4.4.4")).isInstanceOf(RateLimitExceededException.class);
    }

    @Test
    void theIpCapAppliesAcrossClientIds() {
        RateLimiter limiter = newInstance(20, 3, 2);
        limiter.consume(null, "a", "1.1.1.1");
        limiter.consume(null, "b", "1.1.1.1");
        assertThatThrownBy(() -> limiter.consume(null, "c", "1.1.1.1")).isInstanceOf(RateLimitExceededException.class);
        assertThatCode(() -> limiter.consume(null, "c", "2001:db8::1")).doesNotThrowAnyException();
    }

    @Test
    void bucketKeysAreNamespacedAndExpire() {
        newInstance(20, 3, 60).consume(null, "a", "1.2.3.4");

        assertThat(redis.keys("*")).containsExactlyInAnyOrder("rl:client:a", "rl:ip:1.2.3.4");
        assertThat(redis.pttl("rl:client:a")).isPositive()
                .isLessThanOrEqualTo(Duration.ofDays(1).plusMinutes(1).toMillis());
    }

    @Test
    void failsOpenWhenRedisGoesAwayAfterConnecting() {
        try (RedisContainer doomed = new RedisContainer(DockerImageName.parse("redis:7-alpine"))) {
            doomed.start();
            RateLimiter limiter = newInstance(newClient(doomed), 20, 1, 60);
            limiter.consume(null, "c", "1.2.3.4");
            assertThatThrownBy(() -> limiter.consume(null, "c", "1.2.3.4")).isInstanceOf(RateLimitExceededException.class);

            doomed.stop();
            long start = System.nanoTime();
            assertThatCode(() -> limiter.consume(null, "c", "1.2.3.4")).doesNotThrowAnyException();
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(10));
        }
    }

    private RedisClient newClient(RedisContainer container) {
        RedisClient client = RedisClient.create(container.getRedisURI());
        clients.add(client);
        return client;
    }

    /** Daily limits are kept high enough that only the per-minute ones matter. */
    private RateLimiter newInstance(int userPerMinute, int anonPerMinute, int ipPerMinute) {
        return newInstance(newClient(REDIS), userPerMinute, anonPerMinute, ipPerMinute);
    }

    private RateLimiter newInstance(RedisClient client, int userPerMinute, int anonPerMinute, int ipPerMinute) {
        AnalysisProperties props = mock(AnalysisProperties.class);
        when(props.rateLimit()).thenReturn(
                new AnalysisProperties.RateLimit(userPerMinute, 300, anonPerMinute, 30, ipPerMinute, 1));
        RateLimitBucketStore store = new RateLimitBucketStore(() -> client);
        stores.add(store);
        return new RateLimiter(store, props);
    }
}
