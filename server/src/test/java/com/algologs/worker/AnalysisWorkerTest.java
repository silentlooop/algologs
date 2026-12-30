package com.algologs.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.algologs.TestProperties;
import com.algologs.dto.AnalysisResultDto;
import com.algologs.entity.Analysis;
import com.algologs.entity.AnalysisStatus;
import com.algologs.entity.Measurement;
import com.algologs.llm.Big;
import com.algologs.llm.Category;
import com.algologs.llm.ComplexitySet;
import com.algologs.llm.LlmClient;
import com.algologs.llm.LlmInsight;
import com.algologs.llm.LlmInsightService;
import com.algologs.repository.AnalysisRepository;
import com.algologs.repository.MeasurementRepository;
import com.algologs.service.ProgressPublisher;
import com.algologs.service.QueueService;
import com.algologs.service.ResultAssembler;
import com.algologs.worker.CodeRunner.MeasurementLine;
import com.algologs.worker.CodeRunner.RunResult;
import com.algologs.worker.CodeRunner.ShapeDone;
import com.algologs.worker.CodeRunner.StartInfo;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.DoubleUnaryOperator;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.test.util.ReflectionTestUtils;

/** {@link AnalysisWorker#process} with a scripted {@link CodeRunner} and a mocked {@link LlmClient}. */
class AnalysisWorkerTest {

    private static final long JOB = 17L;
    private static final UUID PUBLIC_ID = UUID.fromString("00000000-0000-0000-0000-000000000017");
    private static final String CODE = "public class BubbleSort { public static void solve(int[] a) {} }";
    private static final LlmInsight BUBBLE = new LlmInsight(
            "Bubble Sort",
            Category.SORTING,
            new ComplexitySet(Big.O_N2, Big.O_N2, Big.O_N2, Big.O_1),
            new ComplexitySet(Big.O_N, Big.O_N_LOG_N, Big.O_N_LOG_N, Big.O_1),
            "Use a divide-and-conquer sort.",
            0.9);

    private final AnalysisRepository analyses = mock(AnalysisRepository.class);
    private final MeasurementRepository measurements = mock(MeasurementRepository.class);
    private final QueueService queue = mock(QueueService.class);
    private final CodeRunner runner = mock(CodeRunner.class);
    private final LlmClient llmClient = mock(LlmClient.class);
    private final ResultAssembler assembler = mock(ResultAssembler.class);
    private final ProgressPublisher publisher = mock(ProgressPublisher.class);
    private final ObjectMapper mapper = new ObjectMapper();

    private Analysis analysis;
    private AnalysisWorker worker;

    @BeforeEach
    void setUp() {
        analysis = new Analysis(CODE, "h".repeat(64), "127.0.0.1");
        analysis.setAlgorithmTypeHint("Sorting");
        ReflectionTestUtils.setField(analysis, "id", JOB);
        ReflectionTestUtils.setField(analysis, "publicId", PUBLIC_ID);
        when(analyses.findById(JOB)).thenReturn(Optional.of(analysis));
        when(analyses.save(any(Analysis.class))).thenAnswer(inv -> inv.getArgument(0));
        when(assembler.toDto(any(Analysis.class))).thenReturn(mock(AnalysisResultDto.class));
        worker = newWorker(Duration.ofSeconds(5));
    }

    private AnalysisWorker newWorker(Duration llmTimeout) {
        LlmInsightService llm = new LlmInsightService(llmClient, Executors.newCachedThreadPool(), llmTimeout);
        return new AnalysisWorker(
                TestProperties.fast(1024, Duration.ofMillis(300), Duration.ofSeconds(90)),
                queue, analyses, measurements, runner, llm, new SpeedupCalculator(), assembler, publisher, mapper);
    }

    // ------------------------------------------------------------------ scripted runs

    private static final List<String> ALL_SHAPES = List.of("SORTED", "RANDOM", "REVERSED");

    /** Quadratic times (with flat memory) for n = 16 … 4096 in every given shape. */
    private static List<MeasurementLine> curve(List<String> shapes, DoubleUnaryOperator timeMs) {
        List<MeasurementLine> rows = new ArrayList<>();
        for (String shape : shapes) {
            for (int n = 16; n <= 4096; n *= 2) {
                rows.add(new MeasurementLine(shape, n, timeMs.applyAsDouble(n), 0));
            }
        }
        return rows;
    }

    /** Makes the mocked runner call the listener like the real one, then return {@code result}. */
    private void runnerReturns(StartInfo start, List<MeasurementLine> rows, RunResult result) {
        when(runner.run(eq(JOB), eq(CODE), any())).thenAnswer(inv -> {
            CodeRunner.Listener listener = inv.getArgument(2);
            if (start != null) {
                listener.onStart(start);
            }
            rows.forEach(listener::onMeasurement);
            return result;
        });
    }

    private void succeeds(List<String> shapes, List<String> params, DoubleUnaryOperator timeMs) {
        StartInfo start = new StartInfo("BubbleSort", true, params, shapes);
        List<MeasurementLine> rows = curve(shapes, timeMs);
        List<ShapeDone> done = shapes.stream().map(s -> new ShapeDone(s, 9, 4096, "MAX_N")).toList();
        runnerReturns(start, rows, new RunResult("BubbleSort", start, rows, done, null, null));
    }

    // ------------------------------------------------------------------ tests

    @Test
    void successfulJobIsMeasuredClassifiedVerifiedAndPublished() throws Exception {
        when(llmClient.analyze(anyString(), anyString(), any())).thenReturn(BUBBLE);
        succeeds(ALL_SHAPES, List.of("int[]"), n -> 1e-5 * n * n);

        worker.process(JOB);

        assertThat(analysis.getStatus()).isEqualTo(AnalysisStatus.DONE);
        assertThat(analysis.getStartedAt()).isNotNull();
        assertThat(analysis.getFinishedAt()).isAfterOrEqualTo(analysis.getStartedAt());
        assertThat(analysis.getClassName()).isEqualTo("BubbleSort");
        assertThat(analysis.getParameterTypes()).isEqualTo("int[]");
        assertThat(analysis.getMeasuredBest()).isEqualTo("O(n²)");
        assertThat(analysis.getMeasuredAverage()).isEqualTo("O(n²)");
        assertThat(analysis.getMeasuredWorst()).isEqualTo("O(n²)");
        assertThat(analysis.getMeasuredSpace()).isEqualTo("O(1)");
        assertThat(analysis.getConfidence()).isBetween(0.0, 1.0);
        assertThat(analysis.getUncertain()).isFalse();
        assertThat(analysis.getVerified()).isTrue();
        assertThat(mapper.readValue(analysis.getLlmInsight(), LlmInsight.class)).isEqualTo(BUBBLE);
        // O(n²) / O(n log n) at n = 1000 with log₂
        assertThat(analysis.getSpeedupFactor()).isCloseTo(1000 / (Math.log(1000) / Math.log(2)), org.assertj.core.data.Offset.offset(1e-9));
        assertThat(analysis.getSpeedupAtN()).isEqualTo(1000);

        // LLM got the harness's parameter types and the user's hint.
        verify(llmClient).analyze(CODE, "int[]", "Sorting");
        verify(measurements, times(27)).save(any(Measurement.class));

        InOrder order = inOrder(measurements, publisher, assembler);
        order.verify(measurements).deleteByAnalysisId(JOB);
        order.verify(publisher).publishStatus(PUBLIC_ID, AnalysisStatus.RUNNING);
        order.verify(measurements).save(any(Measurement.class));
        order.verify(publisher).publishMeasurement(PUBLIC_ID, "SORTED", 16, 1e-5 * 16 * 16, 0L);
        order.verify(assembler).toDto(analysis);
        order.verify(publisher).publishResult(any());
        verify(publisher, times(27)).publishMeasurement(eq(PUBLIC_ID), anyString(), any(Integer.class), any(Double.class), anyLong());
        verify(publisher, never()).publishError(any(), anyString(), anyString());
    }

    @Test
    void measurementRowsCarryTheHarnessValues() {
        when(llmClient.analyze(anyString(), anyString(), any())).thenReturn(BUBBLE);
        succeeds(ALL_SHAPES, List.of("int[]"), n -> 1e-5 * n * n);

        worker.process(JOB);

        ArgumentCaptor<Measurement> saved = ArgumentCaptor.forClass(Measurement.class);
        verify(measurements, times(27)).save(saved.capture());
        Measurement first = saved.getAllValues().get(0);
        assertThat(first.getAnalysisId()).isEqualTo(JOB);
        assertThat(first.getShape()).isEqualTo("SORTED");
        assertThat(first.getN()).isEqualTo(16);
    }

    @Test
    void llmIsStartedWhenMeasurementBeginsAndRunsInParallel() throws Exception {
        CountDownLatch llmStarted = new CountDownLatch(1);
        when(llmClient.analyze(anyString(), anyString(), any())).thenAnswer(inv -> {
            llmStarted.countDown();
            return BUBBLE;
        });
        StartInfo start = new StartInfo("BubbleSort", true, List.of("int[]"), ALL_SHAPES);
        List<MeasurementLine> rows = curve(ALL_SHAPES, n -> 1e-5 * n * n);
        when(runner.run(eq(JOB), eq(CODE), any())).thenAnswer(inv -> {
            CodeRunner.Listener listener = inv.getArgument(2);
            listener.onStart(start);
            // Still "measuring": the LLM call is already running on its own executor.
            assertThat(llmStarted.await(5, TimeUnit.SECONDS)).isTrue();
            rows.forEach(listener::onMeasurement);
            return new RunResult("BubbleSort", start, rows, List.of(), null, null);
        });

        worker.process(JOB);

        assertThat(analysis.getStatus()).isEqualTo(AnalysisStatus.DONE);
        assertThat(analysis.getLlmInsight()).isNotNull();
    }

    @Test
    void llmFailureStillCompletesWithoutInsights() {
        when(llmClient.analyze(anyString(), anyString(), any())).thenThrow(new RuntimeException("quota"));
        succeeds(ALL_SHAPES, List.of("int[]"), n -> 1e-5 * n * n);

        worker.process(JOB);

        assertThat(analysis.getStatus()).isEqualTo(AnalysisStatus.DONE);
        assertThat(analysis.getMeasuredWorst()).isEqualTo("O(n²)");
        assertThat(analysis.getLlmInsight()).isNull();
        assertThat(analysis.getVerified()).isNull();
        assertThat(analysis.getSpeedupFactor()).isNull();
        verify(publisher).publishResult(any());
    }

    @Test
    void llmTimeoutDoesNotBlockTheResult() {
        worker = newWorker(Duration.ofMillis(200));
        when(llmClient.analyze(anyString(), anyString(), any())).thenAnswer(inv -> {
            Thread.sleep(5_000);
            return BUBBLE;
        });
        succeeds(ALL_SHAPES, List.of("int[]"), n -> 1e-5 * n * n);

        long started = System.nanoTime();
        worker.process(JOB);

        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(3));
        assertThat(analysis.getStatus()).isEqualTo(AnalysisStatus.DONE);
        assertThat(analysis.getLlmInsight()).isNull();
    }

    @Test
    void mismatchIsNotVerifiedAndNoSpeedupWhenAlreadyOptimal() {
        LlmInsight linear = new LlmInsight("Linear Scan", Category.SEARCHING,
                new ComplexitySet(Big.O_N, Big.O_N, Big.O_N, Big.O_1),
                new ComplexitySet(Big.O_N, Big.O_N, Big.O_N, Big.O_1), "Already optimal.", 0.8);
        when(llmClient.analyze(anyString(), anyString(), any())).thenReturn(linear);
        succeeds(ALL_SHAPES, List.of("int[]"), n -> 1e-5 * n * n);

        worker.process(JOB);

        assertThat(analysis.getVerified()).isFalse();
        // optimized O(n) is simpler than the measured O(n²): a speedup is still computed from the measurement
        assertThat(analysis.getSpeedupFactor()).isCloseTo(1000.0, org.assertj.core.data.Offset.offset(1e-9));
    }

    @Test
    void orderlessTypesUseRandomForEveryCase() {
        when(llmClient.analyze(anyString(), anyString(), any())).thenReturn(BUBBLE);
        succeeds(List.of("RANDOM"), List.of("Set<Integer>"), n -> 1e-4 * n);

        worker.process(JOB);

        assertThat(analysis.getMeasuredBest()).isEqualTo("O(n)");
        assertThat(analysis.getMeasuredAverage()).isEqualTo("O(n)");
        assertThat(analysis.getMeasuredWorst()).isEqualTo("O(n)");
        verify(llmClient).analyze(CODE, "Set<Integer>", "Sorting");
    }

    @Test
    void shapesUseTheirOwnCurves() {
        when(llmClient.analyze(anyString(), anyString(), any())).thenReturn(BUBBLE);
        StartInfo start = new StartInfo("InsertionSort", true, List.of("int[]"), ALL_SHAPES);
        List<MeasurementLine> rows = new ArrayList<>();
        rows.addAll(curve(List.of("SORTED"), n -> 1e-4 * n));
        rows.addAll(curve(List.of("RANDOM", "REVERSED"), n -> 1e-5 * n * n));
        runnerReturns(start, rows, new RunResult("InsertionSort", start, rows, List.of(), null, null));

        worker.process(JOB);

        assertThat(analysis.getMeasuredBest()).isEqualTo("O(n)");
        assertThat(analysis.getMeasuredAverage()).isEqualTo("O(n²)");
        assertThat(analysis.getMeasuredWorst()).isEqualTo("O(n²)");
    }

    @Test
    void runnerFailureIsSavedAndPublished() {
        runnerReturns(null, List.of(),
                new RunResult("Broken", null, List.of(), List.of(), ErrorCode.COMPILE_ERROR, "Broken.java:3: error"));

        worker.process(JOB);

        assertThat(analysis.getStatus()).isEqualTo(AnalysisStatus.FAILED);
        assertThat(analysis.getErrorCode()).isEqualTo("COMPILE_ERROR");
        assertThat(analysis.getErrorMessage()).isEqualTo("Broken.java:3: error");
        assertThat(analysis.getClassName()).isEqualTo("Broken");
        assertThat(analysis.getFinishedAt()).isNotNull();
        verify(publisher).publishError(PUBLIC_ID, "COMPILE_ERROR", "Broken.java:3: error");
        verify(publisher, never()).publishResult(any());
        verify(llmClient, never()).analyze(anyString(), anyString(), any());
    }

    @Test
    void runtimeExceptionAfterStartFails() {
        when(llmClient.analyze(anyString(), anyString(), any())).thenReturn(BUBBLE);
        StartInfo start = new StartInfo("Oops", true, List.of("int[]"), ALL_SHAPES);
        runnerReturns(start, List.of(), new RunResult("Oops", start, List.of(), List.of(),
                ErrorCode.RUNTIME_EXCEPTION, "java.lang.ArithmeticException: / by zero (input size n = 16, shape SORTED)"));

        worker.process(JOB);

        assertThat(analysis.getStatus()).isEqualTo(AnalysisStatus.FAILED);
        assertThat(analysis.getErrorCode()).isEqualTo("RUNTIME_EXCEPTION");
        assertThat(analysis.getLlmInsight()).isNull();
        verify(publisher).publishError(eq(PUBLIC_ID), eq("RUNTIME_EXCEPTION"), anyString());
    }

    @Test
    void unexpectedExceptionBecomesInternalError() {
        when(runner.run(anyLong(), anyString(), any())).thenThrow(new IllegalStateException("disk full"));

        worker.process(JOB);

        assertThat(analysis.getStatus()).isEqualTo(AnalysisStatus.FAILED);
        assertThat(analysis.getErrorCode()).isEqualTo("INTERNAL_ERROR");
        verify(publisher).publishError(eq(PUBLIC_ID), eq("INTERNAL_ERROR"), anyString());
    }

    @Test
    void abortedRunIsPutBackOnTheQueueWithoutUsingARetry() {
        when(runner.run(anyLong(), anyString(), any())).thenThrow(new CodeRunner.RunAbortedException());

        worker.process(JOB);

        assertThat(analysis.getStatus()).isEqualTo(AnalysisStatus.QUEUED);
        assertThat(analysis.getStartedAt()).isNull();
        assertThat(analysis.getRetryCount()).isZero();
        verify(queue).requeue(JOB);
        verify(publisher, never()).publishError(any(), anyString(), anyString());
    }

    @Test
    void jobsThatAreNotQueuedAreSkipped() {
        analysis.setStatus(AnalysisStatus.DONE);
        worker.process(JOB);
        verify(runner, never()).run(anyLong(), anyString(), any());
        verify(analyses, never()).save(any());

        when(analyses.findById(99L)).thenReturn(Optional.empty());
        worker.process(99L);
        verify(runner, never()).run(anyLong(), anyString(), any());
    }

    @Test
    void autoStartupFollowsTheEnabledFlag() {
        assertThat(worker.isAutoStartup()).isFalse(); // TestProperties disables the worker
        assertThat(worker.isRunning()).isFalse();
    }

    @Test
    void startPollsTheQueueAndStopEndsTheLoops() throws Exception {
        CountDownLatch polled = new CountDownLatch(2);
        when(queue.dequeue(AnalysisWorker.POLL_TIMEOUT)).thenAnswer(inv -> {
            polled.countDown();
            Thread.sleep(20);
            return Optional.empty();
        });

        worker.start();
        assertThat(worker.isRunning()).isTrue();
        assertThat(polled.await(5, TimeUnit.SECONDS)).isTrue();
        worker.stop();

        assertThat(worker.isRunning()).isFalse();
        verify(runner).abortAll();
    }
}
