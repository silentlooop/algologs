package com.algologs.harness;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** Runs the harness in-process against fixture classes and checks the NDJSON it prints. */
class HarnessTest {

    /** Small, fast config: 5 sizes (16..256) per shape. */
    static final String FAST = "{\"maxN\":256,\"warmupRuns\":1,\"timedRuns\":3,\"minBatchMs\":0.2,"
            + "\"jitWarmupMs\":5,\"budgetMs\":20000}";

    static final Set<String> TYPES = Set.of("START", "MEASUREMENT", "SHAPE_DONE", "ERROR", "DONE");

    record Result(int code, List<Map<String, Object>> lines, String raw) {
        List<Map<String, Object>> ofType(String type) {
            return lines.stream().filter(l -> type.equals(l.get("type"))).collect(Collectors.toList());
        }

        Map<String, Object> first(String type) {
            return ofType(type).get(0);
        }

        Map<String, Object> last() {
            return lines.get(lines.size() - 1);
        }

        List<Map<String, Object>> measurements(String shape) {
            return ofType("MEASUREMENT").stream().filter(l -> shape.equals(l.get("shape")))
                    .collect(Collectors.toList());
        }

        Map<String, Object> shapeDone(String shape) {
            return ofType("SHAPE_DONE").stream().filter(l -> shape.equals(l.get("shape")))
                    .findFirst().orElseThrow();
        }
    }

    @SuppressWarnings("unchecked")
    static Result run(String className, String config) {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        PrintStream ps = new PrintStream(buf, true, StandardCharsets.UTF_8);
        int code = Harness.run(className, config, ps);
        String raw = buf.toString(StandardCharsets.UTF_8);
        List<Map<String, Object>> lines = new ArrayList<>();
        assertTrue(raw.isEmpty() || raw.endsWith("\n"), "output must end with a newline");
        for (String line : raw.split("\n")) {
            if (line.isEmpty()) continue;
            Object parsed = Harness.parseJson(line);
            assertTrue(parsed instanceof Map, "each line must be a JSON object: " + line);
            Map<String, Object> m = (Map<String, Object>) parsed;
            assertTrue(TYPES.contains(m.get("type")), "unknown line type: " + line);
            lines.add(m);
        }
        return new Result(code, lines, raw);
    }

    static Result run(Class<?> c, String config) {
        return run(c.getName(), config);
    }

    /**
     * Runs a fixture whose call never returns. The harness deliberately leaves the null streams
     * installed after abandoning the worker, so this checks that and then restores them.
     */
    static Result runAbandoning(Class<?> c, String config) {
        PrintStream out = System.out;
        PrintStream err = System.err;
        try {
            Result r = run(c, config);
            assertTrue(System.out != out && System.err != err,
                    "streams must stay redirected while the abandoned worker may still print");
            return r;
        } finally {
            System.setOut(out);
            System.setErr(err);
        }
    }

    static long num(Map<String, Object> line, String key) {
        return ((Number) line.get(key)).longValue();
    }

    static double dbl(Map<String, Object> line, String key) {
        return ((Number) line.get(key)).doubleValue();
    }

    // ------------------------------------------------------------------ fixtures

    public static class BubbleSort {
        public static void solve(int[] arr) {
            int n = arr.length;
            for (int i = 0; i < n - 1; i++) {
                for (int j = 0; j < n - i - 1; j++) {
                    if (arr[j] > arr[j + 1]) {
                        int t = arr[j];
                        arr[j] = arr[j + 1];
                        arr[j + 1] = t;
                    }
                }
            }
        }
    }

    public static class SetSum {
        public static long solve(java.util.Set<Integer> s) {
            long sum = 0;
            for (int x : s) sum += x;
            return sum;
        }
    }

    public static class InstanceSolve {
        private boolean used;

        public int solve(int[] a) {
            if (used) throw new IllegalStateException("receiver reused");
            used = true;
            return a.length;
        }
    }

    public static class MutatesInput {
        public static void solve(int[] a, java.util.List<Integer> l) {
            if (a[0] == -1 || l.get(0) == -1) throw new IllegalStateException("input reused");
            a[0] = -1;
            l.set(0, -1);
        }
    }

    public static class ThrowsAt64 {
        public static void solve(int[] a) {
            if (a.length >= 64) throw new IllegalArgumentException("too big: " + a.length);
        }
    }

    public static class Overflows {
        public static int solve(int n) {
            return solve(n + 1) + 1;
        }
    }

    public static class BadStaticInit {
        static final int X = Integer.parseInt("not a number");

        public static void solve(int[] a) {}
    }

    public static class NoSolve {
        public static void sort(int[] a) {}
    }

    public static class TwoSolves {
        public static void solve(int[] a) {}

        public static void solve(long[] a) {}
    }

    public static class Unsupported {
        public static void solve(int[] a, Integer[] b) {}
    }

    public static class NoDefaultCtor {
        public NoDefaultCtor(int x) {}

        public void solve(int[] a) {}
    }

    public static class PrivateSolve {
        private static int solve(String s) {
            return s.length();
        }
    }

    public static class Sleeper {
        public static void solve(int n) throws InterruptedException {
            Thread.sleep(n / 8);
        }
    }

    public static class ConstantSleep {
        public static void solve(int n) throws InterruptedException {
            Thread.sleep(5);
        }
    }

    public static class HangsScalar {
        public static void solve(int n) throws InterruptedException {
            if (n >= 32) Thread.sleep(600_000);
        }
    }

    public static class HangsSorted {
        public static void solve(int[] a) throws InterruptedException {
            if (a.length >= 32) Thread.sleep(600_000);
        }
    }

    public static class Allocates {
        static Object keep;

        public static void solve(int[] a) {
            keep = new int[a.length];
        }
    }

    public static class Noisy {
        public static void solve(int[] a) {
            System.out.println("{\"type\":\"DONE\"}");
            System.out.print("garbage without newline");
            System.err.println("stderr noise");
        }
    }

    public static class RecordsArgs {
        static volatile int maxN;
        static volatile boolean otherInRange = true;

        public static void solve(int n, long other, boolean flag) {
            if (n > maxN) maxN = n;
            if (other < 0 || other >= n) otherInRange = false;
        }
    }

    public static class SearchTarget {
        public static int solve(int[] a, int target) {
            if (target < 0 || target >= a.length) throw new IllegalStateException("target " + target);
            for (int i = 0; i < a.length; i++) if (a[i] == target) return i;
            return -1;
        }
    }

    public static class GraphBfs {
        public static int solve(java.util.List<java.util.List<Integer>> adj) {
            boolean[] seen = new boolean[adj.size()];
            java.util.ArrayDeque<Integer> q = new java.util.ArrayDeque<>();
            q.add(0);
            seen[0] = true;
            int count = 1;
            while (!q.isEmpty()) {
                for (int v : adj.get(q.poll())) {
                    if (!seen[v]) { seen[v] = true; count++; q.add(v); }
                }
            }
            if (count != adj.size()) throw new IllegalStateException("graph not connected");
            return count;
        }
    }

    // ------------------------------------------------------------------ happy path

    @Test
    void bubbleSortRunsFullLadderForAllShapes() {
        Result r = run(BubbleSort.class, FAST);
        assertEquals(Harness.EXIT_OK, r.code(), r.raw());

        Map<String, Object> start = r.lines().get(0);
        assertEquals("START", start.get("type"));
        assertEquals(BubbleSort.class.getName(), start.get("className"));
        assertEquals(true, start.get("static"));
        assertEquals(List.of("int[]"), start.get("parameterTypes"));
        assertEquals(List.of("SORTED", "RANDOM", "REVERSED"), start.get("shapes"));
        assertEquals(42L, start.get("seed"));

        for (String shape : List.of("SORTED", "RANDOM", "REVERSED")) {
            List<Map<String, Object>> ms = r.measurements(shape);
            assertEquals(List.of(16L, 32L, 64L, 128L, 256L),
                    ms.stream().map(m -> num(m, "n")).collect(Collectors.toList()), shape);
            for (Map<String, Object> m : ms) {
                assertTrue(dbl(m, "timeMs") > 0, "time must be positive: " + m);
                assertTrue(num(m, "memoryBytes") >= 0);
                assertTrue(num(m, "batch") >= 1);
            }
            Map<String, Object> done = r.shapeDone(shape);
            assertEquals("MAX_N", done.get("reason"));
            assertEquals(5L, num(done, "sizes"));
            assertEquals(256L, num(done, "lastN"));
        }
        assertEquals(Map.of("type", "DONE"), r.last());
        assertEquals(1, r.ofType("DONE").size());
    }

    @Test
    void linesAreOrderedPerShape() {
        Result r = run(BubbleSort.class, FAST);
        List<String> order = new ArrayList<>();
        for (Map<String, Object> l : r.lines()) {
            if (!"START".equals(l.get("type")) && !"DONE".equals(l.get("type"))) {
                order.add(l.get("type") + ":" + l.get("shape"));
            }
        }
        // all SORTED lines, its SHAPE_DONE, then RANDOM, then REVERSED
        int sortedDone = order.indexOf("SHAPE_DONE:SORTED");
        int randomFirst = order.indexOf("MEASUREMENT:RANDOM");
        int randomDone = order.indexOf("SHAPE_DONE:RANDOM");
        int reversedFirst = order.indexOf("MEASUREMENT:REVERSED");
        assertTrue(sortedDone < randomFirst && randomFirst < randomDone && randomDone < reversedFirst);
    }

    @Test
    void orderlessTypeMeasuresOnlyRandom() {
        Result r = run(SetSum.class, FAST);
        assertEquals(Harness.EXIT_OK, r.code(), r.raw());
        assertEquals(List.of("RANDOM"), r.first("START").get("shapes"));
        assertEquals(List.of("Set<Integer>"), r.first("START").get("parameterTypes"));
        assertEquals(5, r.measurements("RANDOM").size());
        assertTrue(r.measurements("SORTED").isEmpty());
        assertTrue(r.measurements("REVERSED").isEmpty());
        assertEquals(1, r.ofType("SHAPE_DONE").size());
    }

    @Test
    void graphInputIsConnected() {
        Result r = run(GraphBfs.class, FAST);
        assertEquals(Harness.EXIT_OK, r.code(), r.raw());
        assertEquals(List.of("List<List<Integer>>"), r.first("START").get("parameterTypes"));
    }

    @Test
    void instanceMethodGetsFreshReceiverPerCall() {
        Result r = run(InstanceSolve.class, FAST);
        assertEquals(Harness.EXIT_OK, r.code(), r.raw());
        assertEquals(false, r.first("START").get("static"));
    }

    @Test
    void everyCallGetsAFreshCopyOfTheInput() {
        Result r = run(MutatesInput.class, FAST);
        assertEquals(Harness.EXIT_OK, r.code(), r.raw());
    }

    @Test
    void nonPublicSolveIsAccessible() {
        Result r = run(PrivateSolve.class, FAST);
        assertEquals(Harness.EXIT_OK, r.code(), r.raw());
        assertEquals(List.of("String"), r.first("START").get("parameterTypes"));
    }

    @Test
    void scalarOnlySolveReceivesNAsFirstIntegral() {
        RecordsArgs.maxN = 0;
        RecordsArgs.otherInRange = true;
        Result r = run(RecordsArgs.class, FAST);
        assertEquals(Harness.EXIT_OK, r.code(), r.raw());
        assertEquals(List.of("int", "long", "boolean"), r.first("START").get("parameterTypes"));
        assertEquals(List.of("RANDOM"), r.first("START").get("shapes"));
        assertEquals(256, RecordsArgs.maxN);
        assertTrue(RecordsArgs.otherInRange);
    }

    @Test
    void searchTargetIsRandomBelowN() {
        Result r = run(SearchTarget.class, FAST);
        assertEquals(Harness.EXIT_OK, r.code(), r.raw());
    }

    @Test
    void userPrintsDoNotCorruptOutput() {
        PrintStream before = System.out;
        PrintStream beforeErr = System.err;
        Result r = run(Noisy.class, FAST);
        assertEquals(Harness.EXIT_OK, r.code(), r.raw());
        assertEquals(1, r.ofType("DONE").size());
        assertFalse(r.raw().contains("garbage"));
        assertSame(before, System.out, "System.out must be restored");
        assertSame(beforeErr, System.err, "System.err must be restored");
    }

    // ------------------------------------------------------------------ measurement details

    @Test
    void fastCallsAreBatchedAndSlowCallsAreNot() {
        Result fast = run(BubbleSort.class, FAST);
        assertTrue(num(fast.measurements("SORTED").get(0), "batch") > 1, fast.raw());

        Result slow = run(ConstantSleep.class,
                "{\"maxN\":32,\"warmupRuns\":1,\"timedRuns\":3,\"jitWarmupMs\":0}");
        assertEquals(Harness.EXIT_OK, slow.code(), slow.raw());
        for (Map<String, Object> m : slow.ofType("MEASUREMENT")) {
            assertEquals(1L, num(m, "batch"));
            assertTrue(dbl(m, "timeMs") >= 4.5, "sleep(5) should take ~5 ms: " + m);
        }
    }

    @Test
    void memoryIsAllocatedBytesMinusBaseline() {
        Result r = run(Allocates.class, FAST);
        assertEquals(Harness.EXIT_OK, r.code(), r.raw());
        for (Map<String, Object> m : r.ofType("MEASUREMENT")) {
            long n = num(m, "n");
            long expected = 16 + 4 * n; // int[n]: 16-byte header + 4n
            long got = num(m, "memoryBytes");
            assertTrue(Math.abs(got - expected) <= 64, "n=" + n + " expected ~" + expected + " got " + got);
        }
    }

    @Test
    void nonAllocatingCodeReportsNearZeroMemory() {
        Result r = run(BubbleSort.class, FAST);
        for (Map<String, Object> m : r.ofType("MEASUREMENT")) {
            assertTrue(num(m, "memoryBytes") < 1024, "in-place sort should not allocate: " + m);
        }
    }

    @Test
    void stopsWhenMedianExceedsTimeLimit() {
        Result r = run(Sleeper.class, "{\"maxN\":4096,\"maxMedianMs\":10,\"warmupRuns\":1,"
                + "\"timedRuns\":3,\"jitWarmupMs\":0}");
        assertEquals(Harness.EXIT_OK, r.code(), r.raw());
        Map<String, Object> done = r.shapeDone("RANDOM");
        assertEquals("TIME_LIMIT", done.get("reason"));
        List<Map<String, Object>> ms = r.measurements("RANDOM");
        Map<String, Object> last = ms.get(ms.size() - 1);
        assertTrue(dbl(last, "timeMs") > 10);
        assertEquals(num(last, "n"), num(done, "lastN"));
        assertEquals(ms.size(), num(done, "sizes"));
        assertTrue(num(done, "lastN") < 4096);
        assertEquals(Map.of("type", "DONE"), r.last());
    }

    @Test
    @Timeout(20)
    void stopsWhenShapeBudgetIsUsedUp() {
        Result r = run(ConstantSleep.class, "{\"maxN\":1073741824,\"budgetMs\":300,\"warmupRuns\":1,"
                + "\"timedRuns\":3,\"jitWarmupMs\":0}");
        assertEquals(Harness.EXIT_OK, r.code(), r.raw());
        Map<String, Object> done = r.shapeDone("RANDOM");
        assertEquals("BUDGET", done.get("reason"));
        assertTrue(num(done, "sizes") >= 1 && num(done, "sizes") < 27, r.raw());
        assertEquals(Map.of("type", "DONE"), r.last());
    }

    @Test
    @Timeout(20)
    void watchdogAbandonsACallThatNeverReturns() {
        long t0 = System.nanoTime();
        Result r = runAbandoning(HangsScalar.class, "{\"budgetMs\":800,\"stuckGraceMs\":200,\"warmupRuns\":1,"
                + "\"timedRuns\":3,\"jitWarmupMs\":5}");
        long ms = (System.nanoTime() - t0) / 1_000_000;
        assertEquals(Harness.EXIT_OK, r.code(), r.raw());
        Map<String, Object> done = r.shapeDone("RANDOM");
        assertEquals("BUDGET", done.get("reason"));
        assertEquals(1L, num(done, "sizes"));
        assertEquals(16L, num(done, "lastN"));
        assertEquals(Map.of("type", "DONE"), r.last());
        assertTrue(ms < 5_000, "watchdog should fire shortly after the budget, took " + ms + " ms");
    }

    @Test
    @Timeout(20)
    void watchdogSkipsRemainingShapes() {
        Result r = runAbandoning(HangsSorted.class, "{\"budgetMs\":900,\"stuckGraceMs\":200,\"warmupRuns\":1,"
                + "\"timedRuns\":3,\"jitWarmupMs\":5}");
        assertEquals(Harness.EXIT_OK, r.code(), r.raw());
        assertEquals("BUDGET", r.shapeDone("SORTED").get("reason"));
        assertEquals(1L, num(r.shapeDone("SORTED"), "sizes"));
        for (String s : List.of("RANDOM", "REVERSED")) {
            assertEquals("SKIPPED", r.shapeDone(s).get("reason"));
            assertEquals(0L, num(r.shapeDone(s), "sizes"));
            assertTrue(r.measurements(s).isEmpty());
        }
        assertEquals(Map.of("type", "DONE"), r.last());
    }

    // ------------------------------------------------------------------ errors

    @Test
    void runtimeExceptionReportsClassMessageAndSize() {
        Result r = run(ThrowsAt64.class, FAST);
        assertEquals(Harness.EXIT_USER_ERROR, r.code());
        Map<String, Object> err = r.last();
        assertEquals("ERROR", err.get("type"));
        assertEquals("RUNTIME_EXCEPTION", err.get("errorCode"));
        assertEquals("java.lang.IllegalArgumentException", err.get("exceptionClass"));
        assertEquals("too big: 64", err.get("exceptionMessage"));
        assertEquals(64L, num(err, "n"));
        assertEquals("SORTED", err.get("shape"));
        assertEquals("java.lang.IllegalArgumentException: too big: 64 (input size n = 64, shape SORTED)",
                err.get("message"));
        assertEquals(2, r.measurements("SORTED").size(), "n=16 and n=32 were measured before the failure");
        assertTrue(r.ofType("DONE").isEmpty(), "no DONE after an ERROR");
        assertEquals(1, r.ofType("ERROR").size());
    }

    @Test
    void stackOverflowIsARuntimeException() {
        Result r = run(Overflows.class, FAST);
        assertEquals(Harness.EXIT_USER_ERROR, r.code());
        assertEquals("RUNTIME_EXCEPTION", r.last().get("errorCode"));
        assertEquals("java.lang.StackOverflowError", r.last().get("exceptionClass"));
        assertEquals(16L, num(r.last(), "n"));
    }

    @Test
    void staticInitializerFailureIsARuntimeException() {
        Result r = run(BadStaticInit.class, FAST);
        assertEquals(Harness.EXIT_USER_ERROR, r.code(), r.raw());
        assertEquals("RUNTIME_EXCEPTION", r.last().get("errorCode"));
        assertEquals("java.lang.NumberFormatException", r.last().get("exceptionClass"));
    }

    @Test
    void noSolveMethod() {
        Result r = run(NoSolve.class, FAST);
        assertEquals(Harness.EXIT_USER_ERROR, r.code());
        assertEquals(1, r.lines().size(), "only the ERROR line, no START");
        assertEquals("NO_SOLVE_METHOD", r.last().get("errorCode"));
        assertTrue(((String) r.last().get("message")).contains("solve"));
    }

    @Test
    void multipleSolveMethods() {
        Result r = run(TwoSolves.class, FAST);
        assertEquals(Harness.EXIT_USER_ERROR, r.code());
        assertEquals(1, r.lines().size());
        assertEquals("MULTIPLE_SOLVE_METHODS", r.last().get("errorCode"));
    }

    @Test
    void unsupportedParameterTypeIsNamed() {
        Result r = run(Unsupported.class, FAST);
        assertEquals(Harness.EXIT_USER_ERROR, r.code());
        assertEquals(1, r.lines().size());
        Map<String, Object> err = r.last();
        assertEquals("UNSUPPORTED_PARAMETER_TYPE", err.get("errorCode"));
        assertEquals("Integer[]", err.get("parameterType"));
        assertEquals(1L, num(err, "parameterIndex"));
        assertTrue(((String) err.get("message")).contains("Integer[]"));
    }

    @Test
    void instanceSolveWithoutNoArgConstructor() {
        Result r = run(NoDefaultCtor.class, FAST);
        assertEquals(Harness.EXIT_USER_ERROR, r.code());
        assertEquals("RUNTIME_EXCEPTION", r.last().get("errorCode"));
        assertTrue(((String) r.last().get("message")).contains("no-argument constructor"));
    }

    @Test
    void unknownClassIsAHarnessError() {
        Result r = run("does.not.Exist", FAST);
        assertEquals(Harness.EXIT_HARNESS_ERROR, r.code());
        assertEquals("HARNESS_ERROR", r.last().get("errorCode"));
    }

    @Test
    void missingClassNameIsAHarnessError() {
        Result r = run((String) null, FAST);
        assertEquals(Harness.EXIT_HARNESS_ERROR, r.code());
        assertEquals("HARNESS_ERROR", r.last().get("errorCode"));
    }

    @Test
    void invalidConfigIsAHarnessError() {
        for (String bad : List.of("{", "[]", "{\"maxN\":\"big\"}", "{\"minN\":0}", "{\"timedRuns\":0}",
                "{\"maxN\":8,\"minN\":16}", "{\"warmupRuns\":1.5}")) {
            Result r = run(BubbleSort.class, bad);
            assertEquals(Harness.EXIT_HARNESS_ERROR, r.code(), bad);
            assertEquals("HARNESS_ERROR", r.last().get("errorCode"), bad);
            assertTrue(((String) r.last().get("message")).startsWith("Invalid config"), bad);
        }
    }

    @Test
    void emptyConfigUsesDefaults() {
        // Only checks resolution: NoSolve fails before measuring, so this stays fast.
        Result r = run(NoSolve.class, "");
        assertEquals("NO_SOLVE_METHOD", r.last().get("errorCode"));
    }

    // ------------------------------------------------------------------ JSON helpers

    @Test
    void parsesJsonValues() {
        Object v = Harness.parseJson(" {\"a\": 1, \"b\": -2.5e3, \"c\": [true, false, null, \"x\\n\\\"y\\u00e9\"],"
                + " \"d\": {}, \"e\": [] , \"f\": 12345678901234} ");
        Map<String, Object> expected = new LinkedHashMap<>();
        expected.put("a", 1L);
        expected.put("b", -2500.0);
        List<Object> c = new ArrayList<>();
        c.add(true);
        c.add(false);
        c.add(null);
        c.add("x\n\"yé");
        expected.put("c", c);
        expected.put("d", Map.of());
        expected.put("e", List.of());
        expected.put("f", 12345678901234L);
        assertEquals(expected, v);
        assertNull(Harness.parseJson("null"));
    }

    @Test
    void rejectsMalformedJson() {
        for (String bad : List.of("", "{", "{\"a\"}", "{\"a\":1,}", "[1 2]", "\"open", "tru", "{} x", "{a:1}")) {
            assertThrows(IllegalArgumentException.class, () -> Harness.parseJson(bad), bad);
        }
    }

    @Test
    void writesEscapedJsonThatRoundTrips() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("s", "quote\" backslash\\ newline\n tab\t ctrl\u0001 unicodeé");
        m.put("n", 3L);
        m.put("d", 0.25);
        m.put("whole", 2.0);
        m.put("nan", Double.NaN);
        m.put("b", true);
        m.put("nil", null);
        m.put("l", List.of("a", 1L));
        String json = Harness.toJson(m);
        assertFalse(json.contains("\n"), "NDJSON lines must not contain raw newlines");
        Map<String, Object> back = new LinkedHashMap<>(m);
        back.put("nan", null);
        assertEquals(back, Harness.parseJson(json));
    }

    @Test
    void medianOfOddAndEvenCounts() {
        assertEquals(3.0, Harness.median(new double[] {5, 1, 3}));
        assertEquals(2.5, Harness.median(new double[] {4, 1, 3, 2}));
        assertEquals(7.0, Harness.median(new double[] {7}));
    }
}
