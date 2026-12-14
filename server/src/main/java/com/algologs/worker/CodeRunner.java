package com.algologs.worker;

import com.algologs.config.AnalysisProperties;
import com.algologs.harness.Harness;
import com.algologs.service.CodeGuard;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Compiles and measures one submission in a child JVM. User code never runs inside the server JVM.
 *
 * <ol>
 *   <li>{@link CodeGuard} static check ({@code FORBIDDEN_API}, {@code NO_PUBLIC_CLASS}).
 *   <li>Fresh temp dir; the source is written as {@code ClassName.java}.
 *   <li>{@code javac} with the compile timeout ({@code COMPILE_ERROR} with javac's output).
 *   <li>The {@link Harness} class files are copied from the classpath, and the child JVM is started:
 *       {@code java -Xmx256m -Xss16m -XX:+UseSerialGC -cp <tempDir> com.algologs.harness.Harness <ClassName> <configJson>},
 *       with a minimal environment (no server env vars or secrets).
 *   <li>stdout (NDJSON, see {@code server/docs/harness-protocol.md}) is read line by line while the
 *       child runs; every {@code MEASUREMENT} goes to the {@link Listener} immediately.
 *   <li>When the total job budget runs out, the child's process tree is killed forcibly ({@code TIMEOUT}).
 *       The temp dir is always deleted.
 * </ol>
 *
 * The budget covers the whole run, compilation included. The child runs as the server's OS user,
 * which is non-root in the Docker image.
 */
@Component
public class CodeRunner {

    private static final Logger log = LoggerFactory.getLogger(CodeRunner.class);

    private static final int MAX_COMPILER_OUTPUT = 10_000;
    /** Harness lines are a few hundred bytes; anything longer is not from the harness. */
    static final int MAX_STDOUT_LINE_BYTES = 64 * 1024;
    /** A full run emits a few KB; this caps what untrusted output can make the server read. */
    static final long MAX_STDOUT_BYTES = 4L * 1024 * 1024;
    private static final Duration EXIT_GRACE = Duration.ofSeconds(5);
    private static final String HARNESS_DIR = "com/algologs/harness/";

    /** Live callbacks while the child JVM runs. Exceptions thrown here abort the run (the child is killed). */
    public interface Listener {
        /** The harness found {@code solve} and starts measuring (the {@code START} line). */
        default void onStart(StartInfo start) {}

        /** One measured size of one shape (a {@code MEASUREMENT} line), in arrival order. */
        default void onMeasurement(MeasurementLine measurement) {}
    }

    /** The {@code START} line: canonical parameter types and the shapes that will be measured. */
    public record StartInfo(String className, boolean isStatic, List<String> parameterTypes, List<String> shapes) {

        public StartInfo {
            parameterTypes = List.copyOf(parameterTypes);
            shapes = List.copyOf(shapes);
        }

        /** Only RANDOM is measured (order-less input types): use it for best, average and worst. */
        public boolean orderless() {
            return !shapes.contains("SORTED") && !shapes.contains("REVERSED");
        }
    }

    /** A {@code MEASUREMENT} line. */
    public record MeasurementLine(String shape, int n, double timeMs, long memoryBytes) {}

    /** A {@code SHAPE_DONE} line; {@code reason} is {@code MAX_N}, {@code TIME_LIMIT}, {@code BUDGET} or {@code SKIPPED}. */
    public record ShapeDone(String shape, int sizes, int lastN, String reason) {}

    /**
     * Outcome of a run. On success {@code errorCode} is null and {@code start} is set. On failure the
     * measurements received before the error are still listed.
     */
    public record RunResult(
            String className,
            StartInfo start,
            List<MeasurementLine> measurements,
            List<ShapeDone> shapesDone,
            ErrorCode errorCode,
            String errorMessage) {

        public RunResult {
            measurements = List.copyOf(measurements);
            shapesDone = List.copyOf(shapesDone);
        }

        public boolean ok() {
            return errorCode == null;
        }

        static RunResult failure(String className, ErrorCode code, String message) {
            return new RunResult(className, null, List.of(), List.of(), code, message);
        }
    }

    /** Thrown when {@link #abortAll()} stopped the run (server shutdown); the job should be retried later. */
    public static class RunAbortedException extends RuntimeException {
        public RunAbortedException() {
            super("Run aborted because the server is shutting down");
        }
    }

    private final CodeGuard guard;
    private final ObjectMapper mapper;
    private final AnalysisProperties.Measurement measurement;
    private final Duration jobBudget;
    private final Duration compileTimeout;
    private final int heapMb;
    private final int stackMb;
    private final Path javaBin;
    private final Path javacBin;
    private final ScheduledExecutorService killer;
    private final Set<Process> active = ConcurrentHashMap.newKeySet();
    /** Incremented by {@link #abortAll()}; a run started in an older generation is aborted. */
    private final AtomicLong generation = new AtomicLong();

    public CodeRunner(AnalysisProperties properties, CodeGuard guard, ObjectMapper mapper) {
        this.guard = guard;
        this.mapper = mapper;
        this.measurement = properties.measurement();
        this.jobBudget = properties.job().budget();
        this.compileTimeout = properties.compile().timeout();
        this.heapMb = properties.childJvm().heapMb();
        this.stackMb = properties.childJvm().stackMb();
        Path javaHome = Path.of(System.getProperty("java.home"));
        this.javaBin = tool(javaHome, "java");
        this.javacBin = tool(javaHome, "javac");
        this.killer = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "code-runner-killer");
            t.setDaemon(true);
            return t;
        });
        if ("root".equals(System.getProperty("user.name"))) {
            log.warn("Running as root: user code would run as root too. Run the server as a non-root user.");
        }
    }

    /**
     * Compiles and measures {@code code}. Blocks until the child JVM finished or was killed.
     *
     * @param seed     fixed random seed for input generation (the job id, so results are reproducible)
     * @param listener live callbacks; called on the calling thread
     * @throws RunAbortedException if {@link #abortAll()} was called while running
     */
    public RunResult run(long seed, String code, Listener listener) {
        long deadline = System.nanoTime() + jobBudget.toNanos();
        long gen = generation.get();

        CodeGuard.Result checked = guard.check(code);
        if (!checked.ok()) {
            return RunResult.failure(null, checked.rejection().code(), checked.rejection().message());
        }
        String className = checked.className();

        Path dir = null;
        try {
            dir = Files.createTempDirectory("algologs-job-");
            Files.writeString(dir.resolve(className + ".java"), code, StandardCharsets.UTF_8);

            RunResult compileFailure = compile(dir, className, deadline, gen);
            if (compileFailure != null) {
                return compileFailure;
            }
            copyHarness(dir);
            return measure(dir, className, seed, deadline, listener, gen);
        } catch (IOException e) {
            throw new UncheckedIOException("Could not prepare the run directory", e);
        } finally {
            if (dir != null) {
                deleteRecursively(dir);
            }
        }
    }

    /**
     * Kills every running child (server shutdown). Runs in progress throw {@link RunAbortedException};
     * runs started afterwards are not affected.
     */
    public void abortAll() {
        generation.incrementAndGet();
        active.forEach(CodeRunner::killTree);
    }

    @PreDestroy
    void shutdown() {
        abortAll();
        killer.shutdownNow();
    }

    // ------------------------------------------------------------------ compile

    private RunResult compile(Path dir, String className, long deadline, long gen) throws IOException {
        Duration remaining = remaining(deadline);
        boolean budgetLimited = remaining.compareTo(compileTimeout) < 0;
        Duration timeout = budgetLimited ? remaining : compileTimeout;

        Path logFile = dir.resolve("javac.log");
        ProcessBuilder pb = new ProcessBuilder(
                javacBin.toString(), "-encoding", "UTF-8", "-proc:none", "-nowarn",
                "-d", ".", "-cp", ".", className + ".java")
                .directory(dir.toFile())
                .redirectErrorStream(true)
                .redirectOutput(logFile.toFile());
        minimalEnvironment(pb, dir);

        Process javac = start(pb, gen);
        try {
            if (!javac.waitFor(Math.max(1, timeout.toMillis()), TimeUnit.MILLISECONDS)) {
                killTree(javac);
                checkAborted(gen);
                return budgetLimited
                        ? RunResult.failure(className, ErrorCode.TIMEOUT, timeoutMessage())
                        : RunResult.failure(className, ErrorCode.COMPILE_ERROR,
                                "Compilation did not finish within " + seconds(compileTimeout) + ".");
            }
        } catch (InterruptedException e) {
            killTree(javac);
            Thread.currentThread().interrupt();
            throw new RunAbortedException();
        } finally {
            active.remove(javac);
        }
        checkAborted(gen);
        if (javac.exitValue() != 0) {
            String output = readCapped(logFile, MAX_COMPILER_OUTPUT).replace(dir.toString() + "/", "").strip();
            return RunResult.failure(className, ErrorCode.COMPILE_ERROR,
                    output.isEmpty() ? "javac failed with exit code " + javac.exitValue() : output);
        }
        return null;
    }

    private void copyHarness(Path dir) throws IOException {
        Path target = Files.createDirectories(dir.resolve(HARNESS_DIR));
        for (String name : Harness.CLASS_FILES) {
            try (InputStream in = Harness.class.getResourceAsStream(name)) {
                if (in == null) {
                    throw new IOException("Harness class file not on the classpath: " + name);
                }
                Files.copy(in, target.resolve(name));
            }
        }
    }

    // ------------------------------------------------------------------ measure

    private RunResult measure(
            Path dir, String className, long seed, long deadline, Listener listener, long gen) throws IOException {
        Duration remaining = remaining(deadline);
        if (remaining.isZero()) {
            return RunResult.failure(className, ErrorCode.TIMEOUT, timeoutMessage());
        }
        List<String> command = List.of(
                javaBin.toString(),
                "-Xmx" + heapMb + "m",
                "-Xss" + stackMb + "m",
                "-XX:+UseSerialGC",
                "-cp", dir.toString(),
                Harness.MAIN_CLASS,
                className,
                harnessConfig(seed, remaining));
        Path stderr = dir.resolve("child.err");
        ProcessBuilder pb = new ProcessBuilder(command)
                .directory(dir.toFile())
                .redirectError(stderr.toFile());
        minimalEnvironment(pb, dir);

        AtomicBoolean killedOnBudget = new AtomicBoolean();
        Process child = start(pb, gen);
        child.getOutputStream().close(); // no stdin
        ScheduledFuture<?> budgetKill = killer.schedule(() -> {
            if (child.isAlive()) {
                killedOnBudget.set(true);
                killTree(child);
            }
        }, remaining.toNanos(), TimeUnit.NANOSECONDS);

        StartInfo start = null;
        List<MeasurementLine> measurements = new ArrayList<>();
        List<ShapeDone> shapesDone = new ArrayList<>();
        JsonNode terminal = null;
        String outputLimit = null;
        try (InputStream stdout = child.getInputStream()) {
            BoundedLineReader out = new BoundedLineReader(stdout, MAX_STDOUT_LINE_BYTES, MAX_STDOUT_BYTES);
            String line;
            while (terminal == null && (line = out.readLine()) != null) {
                JsonNode node = parse(line);
                if (node == null) {
                    continue;
                }
                switch (node.path("type").asText()) {
                    case "START" -> {
                        start = new StartInfo(
                                node.path("className").asText(className),
                                node.path("static").asBoolean(),
                                strings(node.path("parameterTypes")),
                                strings(node.path("shapes")));
                        listener.onStart(start);
                    }
                    case "MEASUREMENT" -> {
                        MeasurementLine m = new MeasurementLine(
                                node.path("shape").asText(),
                                node.path("n").asInt(),
                                node.path("timeMs").asDouble(),
                                node.path("memoryBytes").asLong());
                        measurements.add(m);
                        listener.onMeasurement(m);
                    }
                    case "SHAPE_DONE" -> shapesDone.add(new ShapeDone(
                            node.path("shape").asText(),
                            node.path("sizes").asInt(),
                            node.path("lastN").asInt(),
                            node.path("reason").asText()));
                    case "DONE", "ERROR" -> terminal = node;
                    default -> log.debug("Ignoring harness line: {}", line);
                }
            }
            // Nothing follows DONE/ERROR; give the child a moment to exit, then make sure it is gone.
            if (!child.waitFor(EXIT_GRACE.toMillis(), TimeUnit.MILLISECONDS)) {
                killTree(child);
            }
        } catch (BoundedLineReader.LimitExceededException e) {
            killTree(child);
            outputLimit = e.getMessage();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RunAbortedException();
        } finally {
            budgetKill.cancel(false);
            killTree(child);
            active.remove(child);
        }
        checkAborted(gen);

        if (outputLimit != null) {
            log.warn("Killed child JVM for {}: {}", className, outputLimit);
            return new RunResult(className, start, measurements, shapesDone, ErrorCode.INTERNAL_ERROR,
                    "The measurement process produced unexpected output and was stopped. "
                            + "Do not write to standard output directly.");
        }
        if (terminal != null && "ERROR".equals(terminal.path("type").asText())) {
            ErrorCode code = ErrorCode.fromHarness(terminal.path("errorCode").asText(null));
            String message = terminal.path("message").asText("");
            if (code == ErrorCode.INTERNAL_ERROR) {
                log.warn("Harness error for {}: {}", className, message);
                message = "Internal error while measuring your code: " + message;
            }
            return new RunResult(className, start, measurements, shapesDone, code, message);
        }
        if (killedOnBudget.get() || (terminal == null && !remaining(deadline).isPositive())) {
            return new RunResult(className, start, measurements, shapesDone, ErrorCode.TIMEOUT, timeoutMessage());
        }
        if (terminal == null || start == null) {
            int exit = child.exitValue();
            log.warn("Child JVM for {} ended without DONE (exit code {}): {}",
                    className, exit, readCapped(stderr, 2000).strip());
            return new RunResult(className, start, measurements, shapesDone, ErrorCode.INTERNAL_ERROR,
                    "The measurement process ended unexpectedly (exit code " + exit + ").");
        }
        for (ShapeDone shape : shapesDone) {
            // The harness's watchdog gave up on a call that never returned.
            if ("SKIPPED".equals(shape.reason()) || ("BUDGET".equals(shape.reason()) && shape.sizes() == 0)) {
                return new RunResult(className, start, measurements, shapesDone, ErrorCode.TIMEOUT,
                        "solve did not return within the time budget (shape " + firstStuckShape(shapesDone)
                                + "). Is there an infinite loop?");
            }
        }
        return new RunResult(className, start, measurements, shapesDone, null, null);
    }

    private static String firstStuckShape(List<ShapeDone> shapes) {
        return shapes.stream()
                .filter(s -> "BUDGET".equals(s.reason()))
                .map(ShapeDone::shape)
                .findFirst()
                .orElse(shapes.get(0).shape());
    }

    /**
     * Config for the harness. Its own measurement budget is the remaining job budget minus some
     * headroom for JVM startup and shutdown, so the parent's hard kill is only the last resort.
     */
    String harnessConfig(long seed, Duration remaining) {
        long remainingMs = remaining.toMillis();
        long headroomMs = Math.clamp(remainingMs / 6, 500, 15_000);
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("seed", seed);
        config.put("minN", measurement.startN());
        config.put("maxN", measurement.maxN());
        config.put("maxMedianMs", measurement.maxRunTimePerSize().toNanos() / 1e6);
        config.put("budgetMs", Math.max(100, remainingMs - headroomMs));
        config.put("warmupRuns", measurement.warmupRuns());
        config.put("timedRuns", measurement.timedRuns());
        config.put("minBatchMs", measurement.batchMinTime().toNanos() / 1e6);
        try {
            return mapper.writeValueAsString(config);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // ------------------------------------------------------------------ helpers

    private Process start(ProcessBuilder pb, long gen) throws IOException {
        checkAborted(gen);
        Process p = pb.start();
        active.add(p);
        if (generation.get() != gen) { // abortAll() ran between the check and add
            killTree(p);
            active.remove(p);
            throw new RunAbortedException();
        }
        return p;
    }

    private void checkAborted(long gen) {
        if (generation.get() != gen) {
            throw new RunAbortedException();
        }
    }

    /** Only what the tools need: no server env vars (DB passwords, API keys) reach javac or user code. */
    private static void minimalEnvironment(ProcessBuilder pb, Path dir) {
        Map<String, String> env = pb.environment();
        env.clear();
        env.put("PATH", "/usr/local/bin:/usr/bin:/bin");
        env.put("LANG", "C.UTF-8");
        env.put("HOME", dir.toString());
        env.put("TMPDIR", dir.toString());
    }

    static void killTree(Process process) {
        process.descendants().forEach(ProcessHandle::destroyForcibly);
        process.destroyForcibly();
    }

    private JsonNode parse(String line) {
        if (line.isBlank()) {
            return null;
        }
        try {
            return mapper.readTree(line);
        } catch (IOException e) {
            log.warn("Ignoring malformed harness line: {}", line.length() > 200 ? line.substring(0, 200) + "…" : line);
            return null;
        }
    }

    private static List<String> strings(JsonNode array) {
        List<String> values = new ArrayList<>();
        array.forEach(v -> values.add(v.asText()));
        return values;
    }

    private String timeoutMessage() {
        return "The analysis exceeded its total time budget of " + seconds(jobBudget) + " and was stopped.";
    }

    private static String seconds(Duration d) {
        long ms = d.toMillis();
        return ms % 1000 == 0 ? (ms / 1000) + " s" : String.format("%.1f s", ms / 1000.0);
    }

    private static Duration remaining(long deadline) {
        long nanos = deadline - System.nanoTime();
        return nanos > 0 ? Duration.ofNanos(nanos) : Duration.ZERO;
    }

    private static String readCapped(Path file, int maxChars) {
        try {
            if (!Files.exists(file)) {
                return "";
            }
            String text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
            return text.length() > maxChars ? text.substring(0, maxChars) + "\n… (truncated)" : text;
        } catch (IOException e) {
            return "";
        }
    }

    private static Path tool(Path javaHome, String name) {
        Path unix = javaHome.resolve("bin").resolve(name);
        Path windows = javaHome.resolve("bin").resolve(name + ".exe");
        return Files.exists(windows) && !Files.exists(unix) ? windows : unix;
    }

    private static void deleteRecursively(Path dir) {
        try (Stream<Path> paths = Files.walk(dir)) {
            paths.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException e) {
                    log.warn("Could not delete {}: {}", p, e.toString());
                }
            });
        } catch (IOException e) {
            log.warn("Could not clean up {}: {}", dir, e.toString());
        }
    }
}
