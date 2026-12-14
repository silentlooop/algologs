package com.algologs.llm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class LlmInsightServiceTest {

    private static final String CODE = "public class BubbleSort { public static void solve(int[] arr) {} }";

    private final ExecutorService executor = Executors.newFixedThreadPool(2);
    private final LlmClient client = mock(LlmClient.class);

    @AfterEach
    void shutdown() {
        executor.shutdownNow();
    }

    private LlmInsightService service(Duration timeout) {
        return new LlmInsightService(client, executor, timeout);
    }

    @Test
    void success_returnsInsight() {
        LlmInsight insight = LlmTestData.bubbleSort();
        when(client.analyze(CODE, "int[]", "Sorting")).thenReturn(insight);

        Optional<LlmInsight> result =
                service(Duration.ofSeconds(5)).analyzeAsync(CODE, "int[]", "Sorting").join();

        assertThat(result).contains(insight);
        verify(client).analyze(CODE, "int[]", "Sorting");
    }

    @Test
    void runsOnTheDedicatedExecutorNotTheCaller() {
        String[] thread = new String[1];
        when(client.analyze(any(), any(), any())).thenAnswer(inv -> {
            thread[0] = Thread.currentThread().getName();
            return LlmTestData.bubbleSort();
        });

        service(Duration.ofSeconds(5)).analyzeAsync(CODE, "int[]", null).join();

        assertThat(thread[0]).isNotEqualTo(Thread.currentThread().getName()).startsWith("pool-");
    }

    @Test
    void error_completesEmptyAndNeverThrows() {
        when(client.analyze(any(), any(), any())).thenThrow(new IllegalStateException("429 quota"));

        CompletableFuture<Optional<LlmInsight>> future =
                service(Duration.ofSeconds(5)).analyzeAsync(CODE, "int[]", null);

        assertThat(future.join()).isEmpty();
        assertThat(future).isCompletedWithValue(Optional.empty());
    }

    @Test
    void timeout_completesEmptyWithinTheTimeout() {
        CountDownLatch release = new CountDownLatch(1);
        when(client.analyze(any(), any(), any())).thenAnswer(inv -> {
            release.await(10, TimeUnit.SECONDS); // a hung provider
            return LlmTestData.bubbleSort();
        });

        long start = System.nanoTime();
        Optional<LlmInsight> result =
                service(Duration.ofMillis(200)).analyzeAsync(CODE, "int[]", null).join();
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        release.countDown();

        assertThat(result).isEmpty();
        assertThat(elapsedMs).isLessThan(5_000);
    }

    @Test
    void nullInsight_completesEmpty() {
        when(client.analyze(any(), any(), any())).thenReturn(null);

        assertThat(service(Duration.ofSeconds(5)).analyzeAsync(CODE, "int[]", null).join()).isEmpty();
    }

    @Test
    void incompleteInsight_completesEmpty() {
        LlmInsight missingWorst = new LlmInsight(
                "Bubble Sort",
                Category.SORTING,
                new ComplexitySet(Big.O_N2, Big.O_N2, null, Big.O_1),
                LlmTestData.BUBBLE_OPTIMIZED,
                "hint",
                0.5);
        when(client.analyze(any(), any(), any())).thenReturn(missingWorst);

        assertThat(service(Duration.ofSeconds(5)).analyzeAsync(CODE, "int[]", null).join()).isEmpty();
    }

    @Test
    void rejectedSubmission_completesEmpty() {
        LlmInsightService service = new LlmInsightService(
                client,
                task -> {
                    throw new RejectedExecutionException("saturated");
                },
                Duration.ofSeconds(5));

        assertThat(service.analyzeAsync(CODE, "int[]", null).join()).isEmpty();
    }

    @Test
    void noClientConfigured_completesEmptyImmediately() {
        LlmInsightService service = new LlmInsightService(null, executor, Duration.ofSeconds(5));

        assertThat(service.isEnabled()).isFalse();
        assertThat(service.analyzeAsync(CODE, "int[]", null)).isCompletedWithValue(Optional.empty());
    }
}
