package com.algologs.service;

import com.algologs.config.AnalysisProperties;
import com.algologs.exception.QueueFullException;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Service;

/**
 * Redis job queue (a list at {@code algologs.queue.key}). Producers {@code LPUSH}, the worker {@code BRPOP}s,
 * so jobs are processed FIFO. The queue only carries analysis ids; Postgres is the source of truth.
 */
@Service
public class QueueService {

    private static final Logger log = LoggerFactory.getLogger(QueueService.class);

    /** Atomic "LPUSH unless LLEN >= max": returns the new length, or -1 when the queue is full. */
    private static final RedisScript<Long> BOUNDED_LPUSH = RedisScript.of(
            """
            if redis.call('LLEN', KEYS[1]) >= tonumber(ARGV[2]) then
              return -1
            end
            return redis.call('LPUSH', KEYS[1], ARGV[1])
            """,
            Long.class);

    private final StringRedisTemplate redis;
    private final String key;
    private final int maxLength;

    public QueueService(StringRedisTemplate redis, AnalysisProperties properties) {
        this.redis = redis;
        this.key = properties.queue().key();
        this.maxLength = properties.queue().maxLength();
    }

    /**
     * Adds a new job to the queue.
     *
     * @throws QueueFullException if the queue already holds {@code algologs.queue.max-length} jobs
     */
    public void enqueue(long analysisId) {
        Long result = redis.execute(BOUNDED_LPUSH, List.of(key), Long.toString(analysisId), Integer.toString(maxLength));
        if (result == null || result < 0) {
            throw new QueueFullException(maxLength);
        }
        log.debug("Enqueued analysis {} (queue length {})", analysisId, result);
    }

    /**
     * Puts a job back on the queue regardless of the length limit. For jobs that were already accepted
     * (e.g. stuck-job recovery), which must never be dropped.
     */
    public void requeue(long analysisId) {
        redis.opsForList().leftPush(key, Long.toString(analysisId));
    }

    /**
     * Blocking dequeue ({@code BRPOP}) for the worker loop. Waits up to {@code timeout} for a job.
     *
     * <p>Keep {@code timeout} below the Redis client command timeout (Lettuce default 60 s); a few seconds
     * is typical so the worker can notice shutdown.
     *
     * @return the oldest queued analysis id, or empty when the timeout elapsed
     */
    public Optional<Long> dequeue(Duration timeout) {
        if (timeout == null || timeout.isNegative() || timeout.isZero()) {
            throw new IllegalArgumentException("timeout must be positive (0 would block forever)");
        }
        String value = redis.opsForList().rightPop(key, timeout);
        if (value == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(Long.parseLong(value.trim()));
        } catch (NumberFormatException e) {
            log.warn("Dropping malformed queue entry '{}'", value);
            return Optional.empty();
        }
    }

    /** Current number of queued (not yet picked up) jobs. */
    public long length() {
        Long size = redis.opsForList().size(key);
        return size == null ? 0 : size;
    }
}
