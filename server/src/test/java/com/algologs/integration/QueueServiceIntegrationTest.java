package com.algologs.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.algologs.config.AnalysisProperties;
import com.algologs.exception.QueueFullException;
import com.algologs.service.QueueService;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;

/** {@link QueueService} against a real Redis, on a private key with max length 3. */
@IntegrationTest
class QueueServiceIntegrationTest {

    @Autowired
    StringRedisTemplate redis;

    String key;
    QueueService queue;

    @BeforeEach
    void setUp() {
        key = "test:queue:" + UUID.randomUUID();
        AnalysisProperties props = mock(AnalysisProperties.class);
        when(props.queue()).thenReturn(new AnalysisProperties.Queue(key, 3));
        queue = new QueueService(redis, props);
    }

    @AfterEach
    void tearDown() {
        redis.delete(key);
    }

    @Test
    void fifoEnqueueDequeueAndLength() {
        assertThat(queue.length()).isZero();
        queue.enqueue(1);
        queue.enqueue(2);
        queue.enqueue(3);
        assertThat(queue.length()).isEqualTo(3);

        assertThat(queue.dequeue(Duration.ofSeconds(1))).contains(1L);
        assertThat(queue.dequeue(Duration.ofSeconds(1))).contains(2L);
        assertThat(queue.length()).isEqualTo(1);
        assertThat(queue.dequeue(Duration.ofSeconds(1))).contains(3L);
        assertThat(queue.length()).isZero();
    }

    @Test
    void enqueueBeyondMaxLengthThrowsQueueFull() {
        queue.enqueue(1);
        queue.enqueue(2);
        queue.enqueue(3);
        assertThatThrownBy(() -> queue.enqueue(4)).isInstanceOf(QueueFullException.class);
        assertThat(queue.length()).isEqualTo(3);

        queue.dequeue(Duration.ofSeconds(1));
        queue.enqueue(4); // room again
        assertThat(queue.length()).isEqualTo(3);
    }

    @Test
    void requeueIgnoresTheLimit() {
        queue.enqueue(1);
        queue.enqueue(2);
        queue.enqueue(3);
        queue.requeue(9);
        assertThat(queue.length()).isEqualTo(4);
    }

    @Test
    void boundIsAtomicUnderConcurrentSubmits() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Callable<Boolean>> tasks = new ArrayList<>();
            for (int i = 0; i < 20; i++) {
                long id = i;
                tasks.add(() -> {
                    try {
                        queue.enqueue(id);
                        return true;
                    } catch (QueueFullException e) {
                        return false;
                    }
                });
            }
            long accepted = 0;
            for (Future<Boolean> f : pool.invokeAll(tasks)) {
                if (f.get()) {
                    accepted++;
                }
            }
            assertThat(accepted).isEqualTo(3);
            assertThat(queue.length()).isEqualTo(3);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void dequeueBlocksUntilTimeoutWhenEmpty() {
        long start = System.nanoTime();
        Optional<Long> result = queue.dequeue(Duration.ofSeconds(1));
        assertThat(result).isEmpty();
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isGreaterThanOrEqualTo(Duration.ofMillis(900));
    }

    @Test
    void dequeueWakesUpAsSoonAsAJobArrives() throws Exception {
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Optional<Long>> waiting = pool.submit(() -> queue.dequeue(Duration.ofSeconds(10)));
            Thread.sleep(300);
            queue.enqueue(42);
            assertThat(waiting.get(5, java.util.concurrent.TimeUnit.SECONDS)).contains(42L);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void malformedEntryIsSkipped() {
        redis.opsForList().leftPush(key, "not-a-number");
        assertThat(queue.dequeue(Duration.ofSeconds(1))).isEmpty();
        assertThat(queue.length()).isZero();
    }

    @Test
    void zeroTimeoutIsRejected() {
        assertThatThrownBy(() -> queue.dequeue(Duration.ZERO)).isInstanceOf(IllegalArgumentException.class);
    }
}
