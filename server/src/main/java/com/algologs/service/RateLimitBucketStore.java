package com.algologs.service;

import io.github.bucket4j.distributed.ExpirationAfterWriteStrategy;
import io.github.bucket4j.distributed.proxy.ProxyManager;
import io.github.bucket4j.redis.lettuce.Bucket4jLettuce;
import io.lettuce.core.RedisClient;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.codec.ByteArrayCodec;
import io.lettuce.core.codec.RedisCodec;
import io.lettuce.core.codec.StringCodec;
import java.time.Duration;
import java.util.function.Supplier;

/**
 * Redis storage for the rate-limit buckets: a Bucket4j compare-and-swap {@link ProxyManager} on its own Lettuce
 * connection, opened from the app's {@link RedisClient} (same host, port, password, TLS and timeouts as the job
 * queue). Bucket state lives in Redis, so limits survive restarts and are shared by every server instance.
 *
 * <p>The connection is opened on first use, not at startup, so the app still boots while Redis is down; a failed
 * attempt is retried on the next call. Once open, Lettuce reconnects on its own.
 */
public class RateLimitBucketStore implements AutoCloseable {

    /**
     * How long an idle key outlives the moment its bucket would be full again. Past that point the key carries no
     * information (a fresh bucket is identical), so Redis drops it.
     */
    static final Duration KEEP_AFTER_REFILL = Duration.ofSeconds(10);

    /** Upper bound on a single Redis round trip for a limit check; past it the request fails open. */
    static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(2);

    private final Supplier<RedisClient> redisClient;
    private StatefulRedisConnection<String, byte[]> connection; // guarded by this
    private volatile ProxyManager<String> proxyManager;

    public RateLimitBucketStore(Supplier<RedisClient> redisClient) {
        this.redisClient = redisClient;
    }

    /**
     * The proxy manager, connecting to Redis first if needed.
     *
     * @throws RuntimeException if Redis can't be reached
     */
    public ProxyManager<String> proxyManager() {
        ProxyManager<String> manager = proxyManager;
        if (manager != null) {
            return manager;
        }
        synchronized (this) {
            if (proxyManager == null) {
                connection = redisClient.get().connect(RedisCodec.of(StringCodec.UTF8, ByteArrayCodec.INSTANCE));
                proxyManager = Bucket4jLettuce.casBasedBuilder(connection)
                        .expirationAfterWrite(
                                ExpirationAfterWriteStrategy.basedOnTimeForRefillingBucketUpToMax(KEEP_AFTER_REFILL))
                        .requestTimeout(REQUEST_TIMEOUT)
                        .build();
            }
            return proxyManager;
        }
    }

    @Override
    public synchronized void close() {
        if (connection != null) {
            connection.close();
            connection = null;
            proxyManager = null;
        }
    }
}
