package com.algologs.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.algologs.TestcontainersConfiguration;
import com.algologs.dto.AnalysisResultDto;
import com.algologs.dto.AnalyzeRequest;
import com.algologs.dto.AnalyzeResponse;
import com.algologs.dto.DataPoint;
import com.algologs.entity.Analysis;
import com.algologs.entity.AnalysisStatus;
import com.algologs.llm.Big;
import com.algologs.llm.Category;
import com.algologs.llm.ComplexitySet;
import com.algologs.llm.LlmClient;
import com.algologs.llm.LlmInsight;
import com.algologs.repository.AnalysisRepository;
import com.algologs.repository.MeasurementRepository;
import com.algologs.service.ProgressPublisher;
import com.algologs.service.QueueService;
import com.algologs.service.StuckJobRecovery;
import com.algologs.worker.AnalysisWorker;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * End to end with the worker running: POST → Postgres + Redis queue → worker → javac + child JVM →
 * measurements → classification → (mocked) LLM → DONE, read back through GET. Uses its own context
 * (and containers) because the shared {@link IntegrationTest} context disables the worker.
 */
@Testcontainers(disabledWithoutDocker = true)
@Import(TestcontainersConfiguration.class)
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "algologs.worker.enabled=true",
            "algologs.measurement.max-n=8192", // keep the ladder short
        })
@Timeout(180)
class AnalysisWorkerIntegrationTest {

    static final AtomicInteger IP = new AtomicInteger(1);

    private static final String BUBBLE_SORT = """
            public class BubbleSort {
                // %s
                public static void solve(int[] arr) {
                    int n = arr.length;
                    for (int i = 0; i < n - 1; i++) {
                        for (int j = 0; j < n - i - 1; j++) {
                            if (arr[j] > arr[j + 1]) {
                                int temp = arr[j];
                                arr[j] = arr[j + 1];
                                arr[j + 1] = temp;
                            }
                        }
                    }
                }
            }
            """;

    private static final LlmInsight BUBBLE = new LlmInsight(
            "Bubble Sort",
            Category.SORTING,
            new ComplexitySet(Big.O_N2, Big.O_N2, Big.O_N2, Big.O_1),
            new ComplexitySet(Big.O_N, Big.O_N_LOG_N, Big.O_N_LOG_N, Big.O_1),
            "Use a divide-and-conquer sort that splits the array in halves.",
            0.9);

    @MockitoBean
    LlmClient llmClient;

    @MockitoSpyBean
    ProgressPublisher publisher;

    @Autowired
    TestRestTemplate rest;

    @Autowired
    AnalysisRepository analyses;

    @Autowired
    MeasurementRepository measurements;

    @Autowired
    QueueService queue;

    @Autowired
    StuckJobRecovery recovery;

    @Autowired
    AnalysisWorker worker;

    @BeforeEach
    void llm() {
        when(llmClient.analyze(anyString(), anyString(), any())).thenReturn(BUBBLE);
    }

    @Test
    void workerStartsWithTheApplication() {
        assertThat(worker.isRunning()).isTrue();
    }

    @Test
    void bubbleSortIsMeasuredAndCompletedThroughTheQueue() {
        UUID id = submit(BUBBLE_SORT.formatted(UUID.randomUUID()), "Sorting");

        AnalysisResultDto result = awaitTerminal(id);

        assertThat(result.status()).as(result.errorMessage()).isEqualTo(AnalysisStatus.DONE);
        assertThat(result.measured().average()).isEqualTo("O(n²)");
        assertThat(result.measured().worst()).isEqualTo("O(n²)");
        assertThat(result.measured().space()).isEqualTo("O(1)");
        assertThat(result.llmAvailable()).isTrue();
        assertThat(result.algorithmName()).isEqualTo("Bubble Sort");
        assertThat(result.expected().worst()).isEqualTo("O(n²)");
        assertThat(result.verified()).isTrue();
        assertThat(result.speedup()).isNotNull();
        assertThat(result.speedup().atN()).isEqualTo(1000);
        assertThat(result.timeCurve()).extracting(DataPoint::shape).contains("SORTED", "RANDOM", "REVERSED");
        assertThat(result.finishedAt()).isNotNull();

        Analysis row = analyses.findByPublicId(id).orElseThrow();
        assertThat(row.getClassName()).isEqualTo("BubbleSort");
        assertThat(row.getParameterTypes()).isEqualTo("int[]");
        assertThat(row.getStartedAt()).isNotNull();

        verify(llmClient).analyze(anyString(), eq("int[]"), eq("Sorting"));
        verify(publisher).publishStatus(id, AnalysisStatus.RUNNING);
        verify(publisher, atLeast(15)).publishMeasurement(eq(id), anyString(), anyInt(), any(Double.class), anyLong());
        verify(publisher).publishResult(any());
    }

    @Test
    void compileErrorFailsTheJob() {
        String code = "public class Broken {\n    public static void solve(int[] a) { int x = \"s\"; }\n}\n// "
                + UUID.randomUUID();
        UUID id = submit(code, null);

        AnalysisResultDto result = awaitTerminal(id);

        assertThat(result.status()).isEqualTo(AnalysisStatus.FAILED);
        assertThat(result.errorCode()).isEqualTo("COMPILE_ERROR");
        assertThat(result.errorMessage()).contains("Broken.java:2");
        verify(publisher).publishError(eq(id), eq("COMPILE_ERROR"), anyString());
    }

    @Test
    void forbiddenApiFailsTheJob() {
        String code = "public class Exit {\n    public static void solve(int[] a) { System.exit(1); }\n}\n// "
                + UUID.randomUUID();
        AnalysisResultDto result = awaitTerminal(submit(code, null));
        assertThat(result.status()).isEqualTo(AnalysisStatus.FAILED);
        assertThat(result.errorCode()).isEqualTo("FORBIDDEN_API");
    }

    @Test
    void stuckRunningJobIsRecoveredAndThenProcessed() {
        Analysis stuck = new Analysis(BUBBLE_SORT.formatted(UUID.randomUUID()), "s".repeat(64), "203.0.113.1");
        stuck.setStatus(AnalysisStatus.RUNNING);
        stuck.setStartedAt(Instant.now().minus(Duration.ofMinutes(10)));
        stuck = analyses.save(stuck);

        recovery.recover();

        Analysis requeued = analyses.findById(stuck.getId()).orElseThrow();
        assertThat(requeued.getRetryCount()).isEqualTo(1);
        AnalysisResultDto result = awaitTerminal(stuck.getPublicId());
        assertThat(result.status()).as(result.errorMessage()).isEqualTo(AnalysisStatus.DONE);
        assertThat(measurements.findByAnalysisIdOrderByShapeAndN(stuck.getId())).isNotEmpty();
    }

    @Test
    void jobStuckTooOftenIsFailed() {
        Analysis stuck = new Analysis("public class X {}", "x".repeat(64), "203.0.113.2");
        stuck.setStatus(AnalysisStatus.RUNNING);
        stuck.setStartedAt(Instant.now().minus(Duration.ofMinutes(10)));
        stuck.setRetryCount(2);
        stuck = analyses.save(stuck);

        recovery.recover();

        Analysis failed = analyses.findById(stuck.getId()).orElseThrow();
        assertThat(failed.getStatus()).isEqualTo(AnalysisStatus.FAILED);
        assertThat(failed.getErrorCode()).isEqualTo("TIMEOUT");
    }

    // ------------------------------------------------------------------ helpers

    private UUID submit(String code, String hint) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.add("X-Forwarded-For", "198.51.100." + IP.getAndIncrement());
        ResponseEntity<AnalyzeResponse> response = rest.exchange(
                "/api/analyses", HttpMethod.POST, new HttpEntity<>(new AnalyzeRequest(code, hint), headers),
                AnalyzeResponse.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        return response.getBody().publicId();
    }

    private AnalysisResultDto awaitTerminal(UUID id) {
        long deadline = System.nanoTime() + Duration.ofSeconds(150).toNanos();
        AnalysisResultDto result;
        do {
            result = rest.getForObject("/api/analyses/" + id, AnalysisResultDto.class);
            if (result != null && result.status().isTerminal()) {
                return result;
            }
            try {
                Thread.sleep(250);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
            }
        } while (System.nanoTime() < deadline);
        throw new AssertionError("Analysis " + id + " did not finish; last status " + (result == null ? null : result.status()));
    }
}
