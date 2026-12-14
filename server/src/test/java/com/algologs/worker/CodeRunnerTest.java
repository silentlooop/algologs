package com.algologs.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.algologs.TestProperties;
import com.algologs.service.CodeGuard;
import com.algologs.worker.CodeRunner.MeasurementLine;
import com.algologs.worker.CodeRunner.RunResult;
import com.algologs.worker.CodeRunner.StartInfo;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** Really compiles and runs code in a child JVM (no Docker needed). */
@Timeout(value = 60, unit = TimeUnit.SECONDS)
class CodeRunnerTest {

    private static final String BUBBLE_SORT = """
            public class BubbleSort {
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

    private final ObjectMapper mapper = new ObjectMapper();
    private final List<CodeRunner> runners = new ArrayList<>();

    private CodeRunner runner(Duration budget) {
        CodeRunner r = new CodeRunner(
                TestProperties.fast(1024, Duration.ofMillis(50), budget), new CodeGuard(), mapper);
        runners.add(r);
        return r;
    }

    @AfterEach
    void tearDown() {
        runners.forEach(CodeRunner::shutdown);
    }

    /** Records callbacks and checks that measurements arrive while the child still runs. */
    static class Recorder implements CodeRunner.Listener {
        final List<StartInfo> starts = new CopyOnWriteArrayList<>();
        final List<MeasurementLine> measurements = new CopyOnWriteArrayList<>();

        @Override
        public void onStart(StartInfo start) {
            starts.add(start);
        }

        @Override
        public void onMeasurement(MeasurementLine m) {
            measurements.add(m);
        }
    }

    @Test
    void bubbleSortStreamsMeasurementsForAllShapes() {
        Recorder recorder = new Recorder();
        RunResult result = runner(Duration.ofSeconds(45)).run(7, BUBBLE_SORT, recorder);

        assertThat(result.ok()).as(result.errorMessage()).isTrue();
        assertThat(result.className()).isEqualTo("BubbleSort");
        assertThat(recorder.starts).hasSize(1);
        StartInfo start = recorder.starts.get(0);
        assertThat(start.parameterTypes()).containsExactly("int[]");
        assertThat(start.shapes()).containsExactly("SORTED", "RANDOM", "REVERSED");
        assertThat(start.orderless()).isFalse();
        assertThat(result.start()).isEqualTo(start);

        // Every MEASUREMENT line reached the listener, in order, n increasing per shape.
        assertThat(recorder.measurements).isEqualTo(result.measurements());
        for (String shape : List.of("SORTED", "RANDOM", "REVERSED")) {
            List<Integer> ns = recorder.measurements.stream()
                    .filter(m -> m.shape().equals(shape))
                    .map(MeasurementLine::n)
                    .toList();
            assertThat(ns).as(shape).hasSizeGreaterThanOrEqualTo(5).isSorted().startsWith(16, 32, 64);
        }
        assertThat(recorder.measurements).allSatisfy(m -> {
            assertThat(m.timeMs()).isPositive();
            assertThat(m.memoryBytes()).isNotNegative();
        });
        assertThat(result.shapesDone()).extracting(CodeRunner.ShapeDone::shape)
                .containsExactly("SORTED", "RANDOM", "REVERSED");
    }

    @Test
    void measurementsAreDeliveredBeforeTheRunFinishes() throws Exception {
        CompletableFuture<Void> firstMeasurement = new CompletableFuture<>();
        CodeRunner r = runner(Duration.ofSeconds(45));
        CompletableFuture<RunResult> run = CompletableFuture.supplyAsync(() -> r.run(1, BUBBLE_SORT,
                new CodeRunner.Listener() {
                    @Override
                    public void onMeasurement(MeasurementLine m) {
                        firstMeasurement.complete(null);
                    }
                }));
        firstMeasurement.get(30, TimeUnit.SECONDS);
        assertThat(run).as("still running after the first measurement").isNotDone();
        assertThat(run.get(40, TimeUnit.SECONDS).ok()).isTrue();
    }

    @Test
    void orderlessParameterMeasuresOnlyRandom() {
        String code = """
                import java.util.*;
                public class SetSum {
                    public static long solve(Set<Integer> s) {
                        long sum = 0;
                        for (int x : s) sum += x;
                        return sum;
                    }
                }
                """;
        RunResult result = runner(Duration.ofSeconds(45)).run(3, code, new Recorder());
        assertThat(result.ok()).as(result.errorMessage()).isTrue();
        assertThat(result.start().orderless()).isTrue();
        assertThat(result.start().parameterTypes()).containsExactly("Set<Integer>");
        assertThat(result.measurements()).extracting(MeasurementLine::shape).containsOnly("RANDOM");
    }

    @Test
    void compileErrorIncludesJavacOutput() {
        String code = """
                public class Broken {
                    public static void solve(int[] a) {
                        int x = "not an int";
                    }
                }
                """;
        Recorder recorder = new Recorder();
        RunResult result = runner(Duration.ofSeconds(30)).run(1, code, recorder);

        assertThat(result.errorCode()).isEqualTo(ErrorCode.COMPILE_ERROR);
        assertThat(result.errorMessage())
                .contains("Broken.java:3")
                .contains("incompatible types")
                .doesNotContain(System.getProperty("java.io.tmpdir"));
        assertThat(recorder.starts).isEmpty();
    }

    @Test
    void runtimeExceptionIsReportedWithInputSize() {
        String code = """
                public class Oops {
                    public static int solve(int[] a) {
                        return a[a.length];
                    }
                }
                """;
        RunResult result = runner(Duration.ofSeconds(30)).run(1, code, new Recorder());

        assertThat(result.errorCode()).isEqualTo(ErrorCode.RUNTIME_EXCEPTION);
        assertThat(result.errorMessage()).contains("ArrayIndexOutOfBoundsException").contains("n = 16");
    }

    @Test
    void harnessContractErrorsAreMapped() {
        RunResult noSolve = runner(Duration.ofSeconds(30))
                .run(1, "public class A { public static void run(int[] a) {} }", new Recorder());
        assertThat(noSolve.errorCode()).isEqualTo(ErrorCode.NO_SOLVE_METHOD);

        RunResult unsupported = runner(Duration.ofSeconds(30))
                .run(1, "public class B { public static void solve(Integer[] a) {} }", new Recorder());
        assertThat(unsupported.errorCode()).isEqualTo(ErrorCode.UNSUPPORTED_PARAMETER_TYPE);
        assertThat(unsupported.errorMessage()).contains("Integer[]");
    }

    @Test
    void infiniteLoopTimesOutWithinTheBudget() {
        String code = """
                public class Spin {
                    public static void solve(int[] a) {
                        long i = 0;
                        while (a.length >= 0) { i++; }
                    }
                }
                """;
        Duration budget = Duration.ofSeconds(6);
        long started = System.nanoTime();
        RunResult result = runner(budget).run(1, code, new Recorder());
        Duration took = Duration.ofNanos(System.nanoTime() - started);

        assertThat(result.errorCode()).isEqualTo(ErrorCode.TIMEOUT);
        assertThat(took).isLessThan(budget.plusSeconds(3));
    }

    @Test
    void hangOutsideSolveIsHardKilledOnBudget() {
        // Stuck in the static initializer, before the harness's watchdog is running: only the parent's kill helps.
        String code = """
                public class StuckInit {
                    static int x;
                    static { while (x >= 0) { x = (x + 1) % 10; } }
                    public static void solve(int[] a) {}
                }
                """;
        Duration budget = Duration.ofSeconds(5);
        long started = System.nanoTime();
        RunResult result = runner(budget).run(1, code, new Recorder());
        Duration took = Duration.ofNanos(System.nanoTime() - started);

        assertThat(result.errorCode()).isEqualTo(ErrorCode.TIMEOUT);
        assertThat(result.errorMessage()).contains("time budget");
        assertThat(took).isLessThan(budget.plusSeconds(3));
    }

    @Test
    void forbiddenApiIsRejectedBeforeCompiling() {
        String code = """
                public class Net {
                    public static void solve(int[] a) throws Exception {
                        new java.net.Socket("example.com", 80);
                    }
                }
                """;
        RunResult result = runner(Duration.ofSeconds(30)).run(1, code, new Recorder());
        assertThat(result.errorCode()).isEqualTo(ErrorCode.FORBIDDEN_API);
        assertThat(result.errorMessage()).contains("java.net");
    }

    @Test
    void noPublicClass() {
        RunResult result = runner(Duration.ofSeconds(30)).run(1, "class Hidden {}", new Recorder());
        assertThat(result.errorCode()).isEqualTo(ErrorCode.NO_PUBLIC_CLASS);
    }

    @Test
    void tempDirectoriesAreDeleted() throws IOException {
        Set<Path> before = jobDirs();
        CodeRunner r = runner(Duration.ofSeconds(30));
        r.run(1, BUBBLE_SORT.replace("arr[j + 1] = temp;", "arr[j + 1] = temp"), new Recorder()); // compile error
        r.run(1, "public class Oops { public static int solve(int[] a) { return a[-1]; } }", new Recorder());
        assertThat(jobDirs()).isEqualTo(before);
    }

    @Test
    void childGetsNoServerEnvironment() {
        // The child can only report through solve's behavior: throw if any unexpected env var is visible.
        // (__CF_* is added by the macOS JDK itself when spawning a process.)
        String code = """
                public class Env {
                    public static void solve(int[] a) {
                        java.util.Map<String, String> env = System.getenv();
                        for (String k : env.keySet()) {
                            if (!k.equals("PATH") && !k.equals("LANG") && !k.equals("HOME") && !k.equals("TMPDIR")
                                    && !k.startsWith("__CF_")) {
                                throw new IllegalStateException("leaked env var " + k);
                            }
                        }
                    }
                }
                """;
        RunResult result = runner(Duration.ofSeconds(45)).run(1, code, new Recorder());
        assertThat(result.ok()).as(result.errorMessage()).isTrue();
    }

    @Test
    void harnessConfigCarriesSeedLadderAndABudgetBelowTheJobBudget() throws Exception {
        CodeRunner r = runner(Duration.ofSeconds(90));
        JsonNode config = mapper.readTree(r.harnessConfig(17, Duration.ofSeconds(89)));
        assertThat(config.path("seed").asLong()).isEqualTo(17);
        assertThat(config.path("minN").asInt()).isEqualTo(16);
        assertThat(config.path("maxN").asInt()).isEqualTo(1024);
        assertThat(config.path("maxMedianMs").asDouble()).isEqualTo(50.0);
        assertThat(config.path("warmupRuns").asInt()).isEqualTo(3);
        assertThat(config.path("timedRuns").asInt()).isEqualTo(5);
        assertThat(config.path("minBatchMs").asDouble()).isEqualTo(2.0);
        assertThat(config.path("budgetMs").asLong()).isBetween(70_000L, 76_000L);
    }

    @Test
    void abortAllStopsARunningChild() throws Exception {
        CodeRunner r = runner(Duration.ofSeconds(60));
        CompletableFuture<Void> started = new CompletableFuture<>();
        String spin = """
                public class Spin2 {
                    public static void solve(int[] a) { while (a.length >= 0) {} }
                }
                """;
        CompletableFuture<RunResult> run = CompletableFuture.supplyAsync(() -> r.run(1, spin, new CodeRunner.Listener() {
            @Override
            public void onStart(StartInfo start) {
                started.complete(null);
            }
        }));
        started.get(30, TimeUnit.SECONDS);
        r.abortAll();
        assertThatThrownBy(() -> run.get(10, TimeUnit.SECONDS))
                .hasCauseInstanceOf(CodeRunner.RunAbortedException.class);

        // Only runs in flight are aborted: the runner keeps working afterwards (worker restart).
        assertThat(r.run(2, BUBBLE_SORT, new Recorder()).ok()).isTrue();
    }

    private static Set<Path> jobDirs() throws IOException {
        try (Stream<Path> s = Files.list(Path.of(System.getProperty("java.io.tmpdir")))) {
            return s.filter(p -> p.getFileName().toString().startsWith("algologs-job-")).collect(Collectors.toSet());
        }
    }

    @Test
    void rawStdoutFloodIsCutOffWithoutBufferingItInTheServer() {
        // Simulates a CodeGuard bypass: user code writes endlessly to the raw stdout fd (no newline),
        // past the harness's System.out redirect. The parent must stop reading at its line limit.
        CodeGuard permissive = new CodeGuard() {
            @Override
            public Result check(String code) {
                return new Result("Flood", null);
            }
        };
        CodeRunner r = new CodeRunner(
                TestProperties.fast(1024, Duration.ofMillis(50), Duration.ofSeconds(45)), permissive, mapper);
        runners.add(r);
        String code = """
                public class Flood {
                    public static void solve(int[] a) throws Exception {
                        java.io.OutputStream out = new java.io.FileOutputStream(java.io.FileDescriptor.out);
                        byte[] chunk = new byte[1 << 16];
                        java.util.Arrays.fill(chunk, (byte) 'x');
                        while (true) { out.write(chunk); }
                    }
                }
                """;
        long started = System.nanoTime();
        RunResult result = r.run(1, code, new Recorder());

        assertThat(result.errorCode()).isEqualTo(ErrorCode.INTERNAL_ERROR);
        assertThat(result.errorMessage()).contains("unexpected output");
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(20));
    }
}
