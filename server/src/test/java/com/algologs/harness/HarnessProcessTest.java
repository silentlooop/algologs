package com.algologs.harness;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/**
 * Runs the harness exactly as the Runner will: only {@link Harness#CLASS_FILES} copied into a temp
 * directory next to the compiled user class, in a child JVM with the production flags.
 */
class HarnessProcessTest {

    static final String BUBBLE_SORT = """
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

    @TempDir
    Path tmp;

    @Test
    void classFilesListMatchesCompiledPackage() throws URISyntaxException, IOException {
        URL url = Harness.class.getResource("Harness.class");
        assertNotNull(url);
        assumeTrue("file".equals(url.getProtocol()), "classes are not in a directory");
        Path dir = Path.of(url.toURI()).getParent();
        Set<String> actual;
        try (Stream<Path> files = Files.list(dir)) {
            actual = files.map(p -> p.getFileName().toString())
                    .filter(f -> f.endsWith(".class"))
                    // package metadata only (Maven always emits it); never loaded by the child JVM
                    .filter(f -> !f.equals("package-info.class"))
                    .collect(Collectors.toCollection(TreeSet::new));
        }
        assertEquals(actual, new TreeSet<>(Harness.CLASS_FILES),
                "Harness.CLASS_FILES must list every compiled class of com.algologs.harness");
    }

    @Test
    @Timeout(120)
    void childJvmMeasuresBubbleSort() throws Exception {
        Run run = runChild("BubbleSort", BUBBLE_SORT,
                "{\"maxN\":512,\"warmupRuns\":1,\"timedRuns\":3,\"jitWarmupMs\":20,\"seed\":7}");
        assertEquals(0, run.exitCode, run.stdout());
        assertEquals("START", run.lines.get(0).get("type"));
        assertEquals(7L, run.lines.get(0).get("seed"));
        long measurements = run.lines.stream().filter(l -> "MEASUREMENT".equals(l.get("type"))).count();
        assertEquals(3 * 6, measurements, "6 sizes (16..512) x 3 shapes");
        assertEquals(Map.of("type", "DONE"), run.lines.get(run.lines.size() - 1));
    }

    @Test
    @Timeout(120)
    void childJvmReportsRuntimeException() throws Exception {
        String src = """
                public class Broken {
                    public static int solve(int[] a) {
                        return a[a.length];
                    }
                }
                """;
        Run run = runChild("Broken", src, "{\"maxN\":64}");
        assertEquals(Harness.EXIT_USER_ERROR, run.exitCode, run.stdout());
        Map<String, Object> err = run.lines.get(run.lines.size() - 1);
        assertEquals("RUNTIME_EXCEPTION", err.get("errorCode"));
        assertEquals("java.lang.ArrayIndexOutOfBoundsException", err.get("exceptionClass"));
        assertEquals(16L, err.get("n"));
    }

    @Test
    @Timeout(60)
    void childJvmExitsWhenACallNeverReturns() throws Exception {
        String src = """
                public class Spin {
                    static volatile long sink;
                    public static void solve(int n) {
                        if (n >= 32) while (true) sink++;
                    }
                }
                """;
        long t0 = System.nanoTime();
        Run run = runChild("Spin", src, "{\"budgetMs\":1000,\"stuckGraceMs\":300,\"jitWarmupMs\":10}");
        long ms = (System.nanoTime() - t0) / 1_000_000;
        assertEquals(0, run.exitCode, run.stdout());
        Map<String, Object> shapeDone = run.lines.get(run.lines.size() - 2);
        assertEquals("SHAPE_DONE", shapeDone.get("type"));
        assertEquals("BUDGET", shapeDone.get("reason"));
        assertEquals(Map.of("type", "DONE"), run.lines.get(run.lines.size() - 1));
        assertTrue(ms < 20_000, "child should exit soon after the budget, took " + ms + " ms");
    }

    @Test
    @Timeout(60)
    void abandonedCallThatKeepsPrintingCannotWriteAfterDone() throws Exception {
        String src = """
                public class Chatty {
                    public static void solve(int n) {
                        if (n < 32) return;
                        long i = 0;
                        while (true) {
                            System.out.println(i++);
                            System.err.println(i);
                        }
                    }
                }
                """;
        Run run = runChild("Chatty", src, "{\"budgetMs\":1000,\"stuckGraceMs\":300,\"jitWarmupMs\":10}");
        assertEquals(0, run.exitCode, run.stdout());
        for (Map<String, Object> line : run.lines) {
            assertNotNull(line.get("type"), "every stdout line must be harness NDJSON");
        }
        assertEquals("BUDGET", run.lines.get(run.lines.size() - 2).get("reason"));
        assertEquals(Map.of("type", "DONE"), run.lines.get(run.lines.size() - 1), "DONE must be the last line");
    }

    // ------------------------------------------------------------------ helpers

    record Run(int exitCode, List<Map<String, Object>> lines, List<String> raw) {
        String stdout() {
            return String.join("\n", raw);
        }
    }

    @SuppressWarnings("unchecked")
    private Run runChild(String className, String source, String config) throws Exception {
        JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
        assumeTrue(javac != null, "needs a JDK");

        Path harnessDir = tmp.resolve("com/algologs/harness");
        Files.createDirectories(harnessDir);
        for (String file : Harness.CLASS_FILES) {
            try (InputStream in = Harness.class.getResourceAsStream(file)) {
                assertNotNull(in, "missing class resource " + file);
                Files.copy(in, harnessDir.resolve(file));
            }
        }
        Path src = tmp.resolve(className + ".java");
        Files.writeString(src, source);
        assertEquals(0, javac.run(null, null, null, "-d", tmp.toString(), src.toString()), "user code compiles");

        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        ProcessBuilder pb = new ProcessBuilder(java, "-Xmx256m", "-Xss16m", "-XX:+UseSerialGC",
                "-cp", tmp.toString(), Harness.MAIN_CLASS, className, config);
        pb.redirectErrorStream(false);
        pb.redirectError(ProcessBuilder.Redirect.DISCARD);
        Process p = pb.start();
        List<String> raw = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(
                new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) raw.add(line);
        }
        assertTrue(p.waitFor(60, TimeUnit.SECONDS), "child JVM must exit");
        List<Map<String, Object>> lines = new ArrayList<>();
        for (String line : raw) lines.add((Map<String, Object>) Harness.parseJson(line));
        return new Run(p.exitValue(), lines, raw);
    }
}
