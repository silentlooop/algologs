package com.algologs.harness;

import com.algologs.harness.InputGenerator.Kind;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.lang.management.ManagementFactory;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Standalone benchmark harness that runs inside the child JVM.
 *
 * <pre>
 * java -Xmx256m -Xss16m -XX:+UseSerialGC -cp &lt;tempDir&gt; com.algologs.harness.Harness &lt;ClassName&gt; '&lt;configJson&gt;'
 * </pre>
 *
 * <p>It loads the user's class by reflection, finds the single method named {@code solve}, generates
 * inputs for its parameter types ({@link InputGenerator}), measures time and allocated memory on an
 * adaptive size ladder for each {@link Shape}, and prints one JSON object per line (NDJSON) to
 * stdout as each measurement finishes, ending with {@code {"type":"DONE"}}. The config and line
 * formats are documented in {@code server/docs/harness-protocol.md}.
 *
 * <p>Plain Java only: no Spring, no third-party libraries. Everything here is copied into the job's
 * temp directory, so keep {@link #CLASS_FILES} in sync with the compiled classes of this package.
 */
public final class Harness {

    /**
     * Every class file of this package, relative to {@code com/algologs/harness/}. The Runner copies
     * these from the classpath into {@code <tempDir>/com/algologs/harness/}. A unit test checks the
     * list against the compiled output.
     */
    public static final List<String> CLASS_FILES = List.of(
            "Harness.class",
            "InputGenerator.class",
            "InputGenerator$Kind.class",
            "Shape.class");

    /** Fully qualified main class to pass to {@code java}. */
    public static final String MAIN_CLASS = "com.algologs.harness.Harness";

    /** Exit code: finished normally, the last line is {@code DONE}. */
    public static final int EXIT_OK = 0;
    /** Exit code: an {@code ERROR} line about the user's code was printed. */
    public static final int EXIT_USER_ERROR = 1;
    /** Exit code: an {@code ERROR} line with {@code HARNESS_ERROR} was printed. */
    public static final int EXIT_HARNESS_ERROR = 2;

    private static final int MAX_MESSAGE_LENGTH = 2000;

    // ------------------------------------------------------------------ config (defaults)

    long seed = 42L;
    int minN = 16;
    int maxN = 131_072;
    double maxMedianMs = 300;
    long budgetMs = 75_000;
    int warmupRuns = 3;
    int timedRuns = 5;
    double minBatchMs = 2;
    int maxBatch = 1_000_000;
    long maxCopyBytesPerRun = 64L << 20;
    long poolBytes = 16L << 20;
    long stuckGraceMs = 2_000;
    long jitWarmupMs = 100;

    // ------------------------------------------------------------------ state

    private final PrintStream out;
    private final Object lock = new Object();

    // guarded by lock
    private boolean closed;
    private boolean deadlineActive;
    private long shapeDeadline;
    private int shapeIndex = -1;
    private int shapeSizes;
    private int shapeLastN;

    private volatile int exitCode = EXIT_OK;

    /**
     * True once the watchdog gave up on a stuck worker. That worker may still be running user code,
     * so the null System.out/System.err must stay installed: restoring the real streams would let it
     * print after the DONE line.
     */
    volatile boolean abandoned;

    private Class<?> userClass;
    private Method solve;
    private Constructor<?> ctor;
    private Kind[] kinds;
    private List<Shape> shapes;
    private long baselineBytes;
    private long workerThreadId;

    private static final com.sun.management.ThreadMXBean THREADS =
            (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();

    /** Keeps return values reachable so calls are never treated as dead code. */
    static Object sink;

    private Harness(PrintStream out) {
        this.out = out;
    }

    // ------------------------------------------------------------------ entry points

    public static void main(String[] args) {
        PrintStream stdout =
                new PrintStream(new FileOutputStream(FileDescriptor.out), false, StandardCharsets.UTF_8);
        String className = args.length > 0 ? args[0] : null;
        String config = args.length > 1 ? args[1] : "{}";
        int code = run(className, config, stdout);
        stdout.flush();
        // System.exit also stops a worker thread stuck inside a solve call.
        System.exit(code);
    }

    /**
     * Runs the whole measurement and writes NDJSON to {@code out}. While it runs, {@code System.out}
     * and {@code System.err} are redirected to a null stream so user prints cannot corrupt the output.
     *
     * @return one of {@link #EXIT_OK}, {@link #EXIT_USER_ERROR}, {@link #EXIT_HARNESS_ERROR}
     */
    public static int run(String className, String configJson, PrintStream out) {
        Harness h = new Harness(out);
        if (className == null || className.isBlank()) {
            h.harnessError("Usage: Harness <ClassName> [configJson]");
            return h.exitCode;
        }
        try {
            h.configure(configJson == null || configJson.isBlank() ? "{}" : configJson);
        } catch (RuntimeException e) {
            h.harnessError("Invalid config: " + e.getMessage());
            return h.exitCode;
        }
        if (!h.resolve(className)) {
            return h.exitCode;
        }
        h.emitStart();
        PrintStream prevOut = System.out;
        PrintStream prevErr = System.err;
        PrintStream nul = new PrintStream(OutputStream.nullOutputStream());
        System.setOut(nul);
        System.setErr(nul);
        try {
            return h.measure();
        } finally {
            if (!h.abandoned) {
                System.setOut(prevOut);
                System.setErr(prevErr);
            }
        }
    }

    // ------------------------------------------------------------------ config

    @SuppressWarnings("unchecked")
    void configure(String json) {
        Object parsed = parseJson(json);
        if (!(parsed instanceof Map)) {
            throw new IllegalArgumentException("config must be a JSON object");
        }
        Map<String, Object> m = (Map<String, Object>) parsed;
        seed = longOf(m, "seed", seed);
        minN = (int) longOf(m, "minN", minN);
        maxN = (int) longOf(m, "maxN", maxN);
        maxMedianMs = doubleOf(m, "maxMedianMs", maxMedianMs);
        budgetMs = longOf(m, "budgetMs", budgetMs);
        warmupRuns = (int) longOf(m, "warmupRuns", warmupRuns);
        timedRuns = (int) longOf(m, "timedRuns", timedRuns);
        minBatchMs = doubleOf(m, "minBatchMs", minBatchMs);
        maxBatch = (int) longOf(m, "maxBatch", maxBatch);
        maxCopyBytesPerRun = longOf(m, "maxCopyBytesPerRun", maxCopyBytesPerRun);
        poolBytes = longOf(m, "poolBytes", poolBytes);
        stuckGraceMs = longOf(m, "stuckGraceMs", stuckGraceMs);
        jitWarmupMs = longOf(m, "jitWarmupMs", jitWarmupMs);

        require(minN >= 1, "minN must be >= 1");
        require(maxN >= minN, "maxN must be >= minN");
        require(maxN <= (1 << 30), "maxN must be <= 2^30");
        require(maxMedianMs > 0, "maxMedianMs must be > 0");
        require(budgetMs > 0, "budgetMs must be > 0");
        require(warmupRuns >= 0, "warmupRuns must be >= 0");
        require(timedRuns >= 1, "timedRuns must be >= 1");
        require(minBatchMs >= 0, "minBatchMs must be >= 0");
        require(maxBatch >= 1, "maxBatch must be >= 1");
        require(maxCopyBytesPerRun >= 1, "maxCopyBytesPerRun must be >= 1");
        require(poolBytes >= 1, "poolBytes must be >= 1");
        require(stuckGraceMs >= 0, "stuckGraceMs must be >= 0");
        require(jitWarmupMs >= 0, "jitWarmupMs must be >= 0");
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new IllegalArgumentException(message);
    }

    private static long longOf(Map<String, Object> m, String key, long def) {
        Object v = m.get(key);
        if (v == null) return def;
        if (!(v instanceof Number num)) throw new IllegalArgumentException(key + " must be a number");
        double d = num.doubleValue();
        if (d != Math.rint(d)) throw new IllegalArgumentException(key + " must be an integer");
        return num.longValue();
    }

    private static double doubleOf(Map<String, Object> m, String key, double def) {
        Object v = m.get(key);
        if (v == null) return def;
        if (!(v instanceof Number num)) throw new IllegalArgumentException(key + " must be a number");
        return num.doubleValue();
    }

    // ------------------------------------------------------------------ resolution of solve

    private boolean resolve(String className) {
        try {
            userClass = Class.forName(className, false, Harness.class.getClassLoader());
        } catch (ClassNotFoundException | LinkageError e) {
            harnessError("Cannot load class " + className + ": " + e);
            return false;
        }
        List<Method> found = new ArrayList<>();
        try {
            for (Method m : userClass.getDeclaredMethods()) {
                if (m.getName().equals("solve") && !m.isSynthetic() && !m.isBridge()) {
                    found.add(m);
                }
            }
        } catch (LinkageError e) {
            harnessError("Cannot inspect class " + className + ": " + e);
            return false;
        }
        if (found.isEmpty()) {
            contractError("NO_SOLVE_METHOD",
                    "No method named solve found in class " + className + ".", null, -1);
            return false;
        }
        if (found.size() > 1) {
            contractError("MULTIPLE_SOLVE_METHODS",
                    "Found " + found.size() + " methods named solve in class " + className
                            + "; overloads are not allowed, keep exactly one.", null, -1);
            return false;
        }
        solve = found.get(0);
        Type[] types;
        try {
            types = solve.getGenericParameterTypes();
        } catch (RuntimeException | LinkageError e) {
            harnessError("Cannot read parameter types of solve: " + e);
            return false;
        }
        kinds = new Kind[types.length];
        for (int i = 0; i < types.length; i++) {
            kinds[i] = InputGenerator.kindOf(types[i]);
            if (kinds[i] == null) {
                String name = InputGenerator.typeName(types[i]);
                contractError("UNSUPPORTED_PARAMETER_TYPE",
                        "Unsupported parameter type " + name + " (parameter " + (i + 1) + " of solve).",
                        name, i);
                return false;
            }
        }
        shapes = InputGenerator.shapesFor(kinds);
        try {
            solve.setAccessible(true);
            if (!Modifier.isStatic(solve.getModifiers())) {
                if (Modifier.isAbstract(userClass.getModifiers()) || userClass.isInterface()) {
                    instanceError(className + " is abstract, so the instance method solve cannot be called;"
                            + " make solve static or the class concrete.");
                    return false;
                }
                try {
                    ctor = userClass.getDeclaredConstructor();
                } catch (NoSuchMethodException e) {
                    instanceError("solve is an instance method, so " + className
                            + " needs a no-argument constructor (or make solve static).");
                    return false;
                }
                ctor.setAccessible(true);
            }
        } catch (RuntimeException e) {
            harnessError("Cannot access solve: " + e);
            return false;
        }
        return true;
    }

    private void instanceError(String message) {
        Map<String, Object> f = new LinkedHashMap<>();
        f.put("type", "ERROR");
        f.put("errorCode", "RUNTIME_EXCEPTION");
        f.put("message", message);
        f.put("exceptionClass", "java.lang.NoSuchMethodException");
        f.put("exceptionMessage", message);
        emitFinal(f, EXIT_USER_ERROR);
    }

    // ------------------------------------------------------------------ measurement driver

    private int measure() {
        Thread worker = new Thread(null, this::work, "harness-worker", 0);
        worker.setDaemon(true);
        worker.start();
        long graceNanos = stuckGraceMs * 1_000_000L;
        while (true) {
            try {
                worker.join(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return exitCode;
            }
            if (!worker.isAlive()) {
                return exitCode;
            }
            synchronized (lock) {
                if (!closed && deadlineActive && System.nanoTime() - shapeDeadline > graceNanos) {
                    abandonStuckShape();
                    return EXIT_OK;
                }
            }
        }
    }

    /** Called by the watchdog (holding {@link #lock}) when one call outlives the shape budget. */
    private void abandonStuckShape() {
        Shape current = shapes.get(shapeIndex);
        out.print(shapeDoneLine(current, shapeSizes, shapeLastN, "BUDGET"));
        for (int j = shapeIndex + 1; j < shapes.size(); j++) {
            out.print(shapeDoneLine(shapes.get(j), 0, 0, "SKIPPED"));
        }
        out.print("{\"type\":\"DONE\"}\n");
        out.flush();
        closed = true;
        abandoned = true;
    }

    private void work() {
        try {
            workerThreadId = Thread.currentThread().threadId();
            if (THREADS.isThreadAllocatedMemorySupported() && !THREADS.isThreadAllocatedMemoryEnabled()) {
                THREADS.setThreadAllocatedMemoryEnabled(true);
            }
            baselineBytes = measureBaseline();
            long budgetEnd = System.nanoTime() + budgetMs * 1_000_000L;
            for (int i = 0; i < shapes.size(); i++) {
                long now = System.nanoTime();
                long shapeBudget = Math.max(0, (budgetEnd - now) / (shapes.size() - i));
                long deadline = now + shapeBudget;
                synchronized (lock) {
                    if (closed) return;
                    shapeIndex = i;
                    shapeDeadline = deadline;
                    deadlineActive = true;
                    shapeSizes = 0;
                    shapeLastN = 0;
                }
                if (!measureShape(shapes.get(i), deadline)) {
                    return;
                }
            }
            synchronized (lock) {
                deadlineActive = false;
            }
            Map<String, Object> done = new LinkedHashMap<>();
            done.put("type", "DONE");
            emitFinal(done, EXIT_OK);
        } catch (Throwable t) {
            harnessError("Harness failure: " + t);
        }
    }

    /** @return false if an ERROR line was emitted and the run must stop */
    private boolean measureShape(Shape shape, long deadline) throws ReflectiveOperationException {
        int sizes = 0;
        int lastN = 0;
        double prevMedian = -1;
        double lastMedian = -1;
        String reason = "MAX_N";
        for (long nl = minN; nl <= maxN; nl *= 2) {
            int n = (int) nl;
            long now = System.nanoTime();
            if (now - deadline >= 0) {
                reason = "BUDGET";
                break;
            }
            if (lastMedian > 0) {
                double growth = prevMedian > 0 ? Math.min(64, Math.max(1, lastMedian / prevMedian)) : 2;
                double predictedNanos = lastMedian * growth * 1_000_000d * (warmupRuns + timedRuns);
                if (predictedNanos > deadline - now) {
                    reason = "BUDGET";
                    break;
                }
            }
            double[] r;
            try {
                if (sizes == 0 && nl == minN && jitWarmupMs > 0) {
                    jitWarmup(shape, n, deadline);
                }
                r = measureSize(shape, n, deadline);
            } catch (InvocationTargetException e) {
                userError(e.getCause() != null ? e.getCause() : e, shape, n);
                return false;
            } catch (ExceptionInInitializerError e) {
                userError(e.getCause() != null ? e.getCause() : e, shape, n);
                return false;
            } catch (OutOfMemoryError | StackOverflowError e) {
                userError(e, shape, n);
                return false;
            }
            if (r == null) {
                reason = "BUDGET";
                break;
            }
            Map<String, Object> f = new LinkedHashMap<>();
            f.put("type", "MEASUREMENT");
            f.put("shape", shape.name());
            f.put("n", n);
            f.put("timeMs", r[0]);
            f.put("memoryBytes", (long) r[1]);
            f.put("batch", (long) r[2]);
            emit(f);
            sizes++;
            lastN = n;
            prevMedian = lastMedian;
            lastMedian = r[0];
            synchronized (lock) {
                shapeSizes = sizes;
                shapeLastN = lastN;
            }
            if (r[0] > maxMedianMs) {
                reason = "TIME_LIMIT";
                break;
            }
        }
        synchronized (lock) {
            if (!closed) {
                out.print(shapeDoneLine(shape, sizes, lastN, reason));
                out.flush();
            }
        }
        return true;
    }

    /**
     * Calls {@code solve} repeatedly at the smallest size (fresh copies, nothing emitted) for up to
     * {@link #jitWarmupMs}, so the JIT has compiled the user's code before the first measured size.
     */
    private void jitWarmup(Shape shape, int n, long deadline) throws ReflectiveOperationException {
        Object[] base = InputGenerator.generateArgs(kinds, n, shape, seed);
        long end = Math.min(System.nanoTime() + jitWarmupMs * 1_000_000L, deadline);
        for (int i = 0; i < 100_000 && System.nanoTime() - end < 0; i++) {
            sink = solve.invoke(newReceiver(), InputGenerator.copyArgs(kinds, base));
        }
    }

    /**
     * Measures one size.
     *
     * @return {@code {medianTimeMs, memoryBytes, batch}} or {@code null} if the shape budget ran out
     */
    private double[] measureSize(Shape shape, int n, long deadline) throws ReflectiveOperationException {
        Object[] base = InputGenerator.generateArgs(kinds, n, shape, seed);

        // Size of one fresh copy (arguments + receiver), used to bound pre-generated copies.
        long a0 = allocated();
        Object[] firstArgs = InputGenerator.copyArgs(kinds, base);
        Object firstReceiver = newReceiver();
        long inputBytes = Math.max(1, allocated() - a0);

        // Warm-up: untimed for the result, but used to seed the batch size and the budget check.
        long lastCallNanos = -1;
        for (int i = 0; i < warmupRuns; i++) {
            Object[] args = i == 0 ? firstArgs : InputGenerator.copyArgs(kinds, base);
            Object receiver = i == 0 ? firstReceiver : newReceiver();
            long t0 = System.nanoTime();
            sink = solve.invoke(receiver, args);
            lastCallNanos = System.nanoTime() - t0;
            long now = System.nanoTime();
            long callsLeft = (warmupRuns - 1L - i) + timedRuns;
            if (now - deadline >= 0 || (double) lastCallNanos * callsLeft > deadline - now) {
                return null;
            }
        }
        firstArgs = null;
        firstReceiver = null;

        // Auto-batching: repeat the call k times until one batch takes >= minBatchMs.
        double minBatchNanos = minBatchMs * 1_000_000d;
        int kCap = (int) Math.max(1, Math.min(maxBatch, maxCopyBytesPerRun / inputBytes));
        int k = 1;
        if (lastCallNanos < 0 || lastCallNanos < minBatchNanos) {
            if (lastCallNanos > 0) {
                k = (int) Math.min(kCap, Math.max(1, Math.ceil(minBatchNanos * 1.2 / lastCallNanos)));
            }
            while (true) {
                long[] b = runBatch(base, inputBytes, k);
                if (b[0] >= minBatchNanos || k >= kCap) break;
                if (System.nanoTime() - deadline >= 0) return null;
                double factor = b[0] <= 0 ? 16 : Math.min(16, minBatchNanos * 1.2 / b[0]);
                k = (int) Math.min(kCap, Math.max(2L * k, (long) Math.ceil(k * factor)));
            }
        }

        System.gc();
        double[] times = new double[timedRuns];
        double[] mem = new double[timedRuns];
        for (int r = 0; r < timedRuns; r++) {
            long[] b = runBatch(base, inputBytes, k);
            times[r] = b[0] / 1_000_000d / k;
            mem[r] = (double) b[1] / k;
            if (r < timedRuns - 1 && System.nanoTime() - deadline >= 0) {
                return null;
            }
        }
        double memory = Math.max(0, Math.round(median(mem) - baselineBytes));
        return new double[] {median(times), memory, k};
    }

    /**
     * Runs {@code k} calls, each on a fresh pre-generated copy. Copies are created in pools of at
     * most {@link #poolBytes} before each timed segment, so copying is never timed.
     *
     * @return {@code {totalNanos, totalAllocatedBytes}} for the k calls
     */
    private long[] runBatch(Object[] base, long inputBytes, int k) throws ReflectiveOperationException {
        int pool = (int) Math.max(1, Math.min(k, poolBytes / inputBytes));
        Object[] receivers = new Object[pool];
        Object[][] argv = new Object[pool][];
        long nanos = 0;
        long alloc = 0;
        int done = 0;
        while (done < k) {
            int c = Math.min(pool, k - done);
            for (int i = 0; i < c; i++) {
                argv[i] = InputGenerator.copyArgs(kinds, base);
                receivers[i] = newReceiver();
            }
            Method m = solve;
            long a0 = allocated();
            long t0 = System.nanoTime();
            for (int i = 0; i < c; i++) {
                sink = m.invoke(receivers[i], argv[i]);
            }
            long t1 = System.nanoTime();
            long a1 = allocated();
            nanos += t1 - t0;
            alloc += a1 - a0;
            Arrays.fill(argv, 0, c, null);
            Arrays.fill(receivers, 0, c, null);
            done += c;
        }
        return new long[] {nanos, alloc};
    }

    private Object newReceiver() throws ReflectiveOperationException {
        return ctor == null ? null : ctor.newInstance();
    }

    private long allocated() {
        return THREADS.getThreadAllocatedBytes(workerThreadId);
    }

    /** Median allocation of invoking an empty method through the same reflective path. */
    private long measureBaseline() throws ReflectiveOperationException {
        Method noop = Harness.class.getDeclaredMethod("noop");
        Object[] none = new Object[0];
        for (int i = 0; i < 2_000; i++) {
            sink = noop.invoke(null, none);
        }
        double[] d = new double[101];
        for (int i = 0; i < d.length; i++) {
            long a0 = allocated();
            sink = noop.invoke(null, none);
            d[i] = allocated() - a0;
        }
        return Math.max(0, Math.round(median(d)));
    }

    /** Empty method used for the memory baseline. */
    static void noop() {}

    static double median(double[] values) {
        double[] s = values.clone();
        Arrays.sort(s);
        int mid = s.length / 2;
        return s.length % 2 == 1 ? s[mid] : (s[mid - 1] + s[mid]) / 2;
    }

    // ------------------------------------------------------------------ output

    private void emitStart() {
        Map<String, Object> f = new LinkedHashMap<>();
        f.put("type", "START");
        f.put("className", userClass.getName());
        f.put("static", Modifier.isStatic(solve.getModifiers()));
        List<Object> types = new ArrayList<>();
        for (Kind k : kinds) types.add(k.label);
        f.put("parameterTypes", types);
        List<Object> shapeNames = new ArrayList<>();
        for (Shape s : shapes) shapeNames.add(s.name());
        f.put("shapes", shapeNames);
        f.put("seed", seed);
        f.put("minN", minN);
        f.put("maxN", maxN);
        emit(f);
    }

    private String shapeDoneLine(Shape shape, int sizes, int lastN, String reason) {
        Map<String, Object> f = new LinkedHashMap<>();
        f.put("type", "SHAPE_DONE");
        f.put("shape", shape.name());
        f.put("sizes", sizes);
        f.put("lastN", lastN);
        f.put("reason", reason);
        return toJson(f) + "\n";
    }

    private void userError(Throwable cause, Shape shape, int n) {
        String cls = cause.getClass().getName();
        String msg = truncate(cause.getMessage());
        Map<String, Object> f = new LinkedHashMap<>();
        f.put("type", "ERROR");
        f.put("errorCode", "RUNTIME_EXCEPTION");
        f.put("message", cls + (msg != null ? ": " + msg : "") + " (input size n = " + n + ", shape " + shape + ")");
        f.put("exceptionClass", cls);
        f.put("exceptionMessage", msg);
        f.put("n", n);
        f.put("shape", shape.name());
        emitFinal(f, EXIT_USER_ERROR);
    }

    private void contractError(String code, String message, String parameterType, int parameterIndex) {
        Map<String, Object> f = new LinkedHashMap<>();
        f.put("type", "ERROR");
        f.put("errorCode", code);
        f.put("message", message);
        if (parameterType != null) {
            f.put("parameterType", parameterType);
            f.put("parameterIndex", parameterIndex);
        }
        emitFinal(f, EXIT_USER_ERROR);
    }

    private void harnessError(String message) {
        Map<String, Object> f = new LinkedHashMap<>();
        f.put("type", "ERROR");
        f.put("errorCode", "HARNESS_ERROR");
        f.put("message", truncate(message));
        emitFinal(f, EXIT_HARNESS_ERROR);
    }

    private void emit(Map<String, Object> fields) {
        String line = toJson(fields) + "\n";
        synchronized (lock) {
            if (closed) return;
            out.print(line);
            out.flush();
        }
    }

    /** Emits a terminal line (DONE or ERROR); nothing is printed after it. */
    private void emitFinal(Map<String, Object> fields, int code) {
        String line = toJson(fields) + "\n";
        synchronized (lock) {
            if (closed) return;
            exitCode = code;
            out.print(line);
            out.flush();
            closed = true;
        }
    }

    private static String truncate(String s) {
        if (s == null || s.length() <= MAX_MESSAGE_LENGTH) return s;
        return s.substring(0, MAX_MESSAGE_LENGTH) + "...";
    }

    // ------------------------------------------------------------------ minimal JSON

    /** Serializes maps, lists, strings, numbers, booleans and null. */
    static String toJson(Object v) {
        StringBuilder sb = new StringBuilder();
        writeJson(sb, v);
        return sb.toString();
    }

    private static void writeJson(StringBuilder sb, Object v) {
        if (v == null) {
            sb.append("null");
        } else if (v instanceof String s) {
            quote(sb, s);
        } else if (v instanceof Double || v instanceof Float) {
            double d = ((Number) v).doubleValue();
            if (Double.isNaN(d) || Double.isInfinite(d)) {
                sb.append("null");
            } else if (d == Math.rint(d) && Math.abs(d) < 1e15) {
                sb.append((long) d).append(".0");
            } else {
                sb.append(d);
            }
        } else if (v instanceof Number || v instanceof Boolean) {
            sb.append(v);
        } else if (v instanceof Map<?, ?> m) {
            sb.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> e : m.entrySet()) {
                if (!first) sb.append(',');
                first = false;
                quote(sb, String.valueOf(e.getKey()));
                sb.append(':');
                writeJson(sb, e.getValue());
            }
            sb.append('}');
        } else if (v instanceof List<?> l) {
            sb.append('[');
            for (int i = 0; i < l.size(); i++) {
                if (i > 0) sb.append(',');
                writeJson(sb, l.get(i));
            }
            sb.append(']');
        } else {
            quote(sb, String.valueOf(v));
        }
    }

    private static void quote(StringBuilder sb, String s) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                case '\b': sb.append("\\b"); break;
                case '\f': sb.append("\\f"); break;
                default:
                    if (c < 0x20 || c == ' ' || c == ' ') {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
            }
        }
        sb.append('"');
    }

    /**
     * Parses JSON into {@code Map<String,Object>} (insertion ordered), {@code List<Object>}, {@code
     * String}, {@code Long} (integers), {@code Double}, {@code Boolean} or {@code null}.
     */
    static Object parseJson(String s) {
        int[] pos = {0};
        Object v = readValue(s, pos);
        skipWs(s, pos);
        if (pos[0] != s.length()) {
            throw new IllegalArgumentException("unexpected character at position " + pos[0]);
        }
        return v;
    }

    private static Object readValue(String s, int[] p) {
        skipWs(s, p);
        if (p[0] >= s.length()) throw new IllegalArgumentException("unexpected end of JSON");
        char c = s.charAt(p[0]);
        if (c == '{') return readObject(s, p);
        if (c == '[') return readArray(s, p);
        if (c == '"') return readString(s, p);
        if (s.startsWith("true", p[0])) { p[0] += 4; return Boolean.TRUE; }
        if (s.startsWith("false", p[0])) { p[0] += 5; return Boolean.FALSE; }
        if (s.startsWith("null", p[0])) { p[0] += 4; return null; }
        if (c == '-' || (c >= '0' && c <= '9')) return readNumber(s, p);
        throw new IllegalArgumentException("unexpected character '" + c + "' at position " + p[0]);
    }

    private static Map<String, Object> readObject(String s, int[] p) {
        Map<String, Object> m = new LinkedHashMap<>();
        p[0]++; // {
        skipWs(s, p);
        if (p[0] < s.length() && s.charAt(p[0]) == '}') { p[0]++; return m; }
        while (true) {
            skipWs(s, p);
            if (p[0] >= s.length() || s.charAt(p[0]) != '"') {
                throw new IllegalArgumentException("expected a string key at position " + p[0]);
            }
            String key = readString(s, p);
            skipWs(s, p);
            expect(s, p, ':');
            m.put(key, readValue(s, p));
            skipWs(s, p);
            if (p[0] < s.length() && s.charAt(p[0]) == ',') { p[0]++; continue; }
            expect(s, p, '}');
            return m;
        }
    }

    private static List<Object> readArray(String s, int[] p) {
        List<Object> l = new ArrayList<>();
        p[0]++; // [
        skipWs(s, p);
        if (p[0] < s.length() && s.charAt(p[0]) == ']') { p[0]++; return l; }
        while (true) {
            l.add(readValue(s, p));
            skipWs(s, p);
            if (p[0] < s.length() && s.charAt(p[0]) == ',') { p[0]++; continue; }
            expect(s, p, ']');
            return l;
        }
    }

    private static String readString(String s, int[] p) {
        StringBuilder sb = new StringBuilder();
        p[0]++; // opening quote
        while (p[0] < s.length()) {
            char c = s.charAt(p[0]++);
            if (c == '"') return sb.toString();
            if (c != '\\') { sb.append(c); continue; }
            if (p[0] >= s.length()) break;
            char e = s.charAt(p[0]++);
            switch (e) {
                case '"': sb.append('"'); break;
                case '\\': sb.append('\\'); break;
                case '/': sb.append('/'); break;
                case 'b': sb.append('\b'); break;
                case 'f': sb.append('\f'); break;
                case 'n': sb.append('\n'); break;
                case 'r': sb.append('\r'); break;
                case 't': sb.append('\t'); break;
                case 'u':
                    if (p[0] + 4 > s.length()) throw new IllegalArgumentException("bad \\u escape");
                    sb.append((char) Integer.parseInt(s.substring(p[0], p[0] + 4), 16));
                    p[0] += 4;
                    break;
                default:
                    throw new IllegalArgumentException("bad escape \\" + e);
            }
        }
        throw new IllegalArgumentException("unterminated string");
    }

    private static Object readNumber(String s, int[] p) {
        int start = p[0];
        boolean fractional = false;
        while (p[0] < s.length()) {
            char c = s.charAt(p[0]);
            if (c == '.' || c == 'e' || c == 'E') fractional = true;
            else if (!(c == '-' || c == '+' || (c >= '0' && c <= '9'))) break;
            p[0]++;
        }
        String num = s.substring(start, p[0]);
        try {
            if (!fractional) {
                try {
                    return Long.parseLong(num);
                } catch (NumberFormatException overflow) {
                    return Double.parseDouble(num);
                }
            }
            return Double.parseDouble(num);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("bad number '" + num + "'");
        }
    }

    private static void expect(String s, int[] p, char c) {
        if (p[0] >= s.length() || s.charAt(p[0]) != c) {
            throw new IllegalArgumentException("expected '" + c + "' at position " + p[0]);
        }
        p[0]++;
    }

    private static void skipWs(String s, int[] p) {
        while (p[0] < s.length() && Character.isWhitespace(s.charAt(p[0]))) p[0]++;
    }
}
