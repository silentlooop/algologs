package com.algologs.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.algologs.worker.ErrorCode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

class CodeGuardTest {

    private final CodeGuard guard = new CodeGuard();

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

    @Test
    void acceptsPlainAlgorithmAndFindsClassName() {
        CodeGuard.Result result = guard.check(BUBBLE_SORT);
        assertThat(result.ok()).isTrue();
        assertThat(result.className()).isEqualTo("BubbleSort");
    }

    @Test
    void findsClassNameWithModifiersAndImports() {
        String code = """
                import java.util.*;

                class Helper {}

                public final class MergeSort {
                    public void solve(List<Integer> xs) { Collections.sort(xs); }
                }
                """;
        assertThat(guard.check(code).className()).isEqualTo("MergeSort");
    }

    @Test
    void allowsCommonLibraryTypesWhoseNamesContainBlockedWords() {
        String code = """
                import java.util.concurrent.ThreadLocalRandom;
                public class Ok {
                    public static int solve(int[] a) {
                        try { return a[0]; } catch (RuntimeException e) { return -1; }
                    }
                    static int profile(int x) { return x; } // "Files" in a comment, Threads, Runtimes
                }
                """;
        assertThat(guard.check(code).ok()).isTrue();
    }

    @Test
    void noPublicClass() {
        CodeGuard.Result result = guard.check("class Hidden { static void solve(int[] a) {} }");
        assertThat(result.ok()).isFalse();
        assertThat(result.rejection().code()).isEqualTo(ErrorCode.NO_PUBLIC_CLASS);
    }

    @Test
    void publicClassOnlyInsideCommentOrStringDoesNotCount() {
        String code = """
                // public class Fake {}
                class Real { String s = "public class AlsoFake"; }
                """;
        assertThat(guard.check(code).rejection().code()).isEqualTo(ErrorCode.NO_PUBLIC_CLASS);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "java.net.Socket s = null;",
        "java.nio.file.Path p = null;",
        "java.io.File f = null;",
        "Object f = new File(\"x\");",
        "Object in = new FileInputStream(\"x\");",
        "Object out = new FileOutputStream(\"x\");",
        "Object pb = new ProcessBuilder(\"ls\");",
        "Object r = Runtime.getRuntime();",
        "{ System.exit(1); }",
        "{ System . exit(1); }",
        "Object t = new Thread(() -> {});",
        "java.util.concurrent.ExecutorService ex = null;",
        "java.lang.reflect.Method m = null;",
        "Object cl = getClass().getClassLoader();",
        "Object u = sun.misc.Unsafe.class;",
        "Object i = jdk.internal.misc.VM.class;",
        "{ try { Class.forName(\"java.lang.Runtime\"); } catch (Exception e) {} }",
        "Object w = new java.io.FileWriter(java.io.FileDescriptor.out);",
        "Object r = new FileReader(\"x\");",
        "Object f = new RandomAccessFile(\"x\", \"r\");",
    })
    void rejectsForbiddenApis(String member) {
        String code = "public class Evil {\n    " + member + "\n    public static void solve(int[] a) {}\n}\n";
        CodeGuard.Result result = guard.check(code);
        assertThat(result.ok()).as(member).isFalse();
        assertThat(result.rejection().code()).isEqualTo(ErrorCode.FORBIDDEN_API);
        assertThat(result.rejection().message()).contains("line 2");
    }

    @Test
    void rejectsForbiddenImport() {
        CodeGuard.Result result = guard.check("import java.net.URL;\npublic class A { public static void solve(int n) {} }");
        assertThat(result.rejection().code()).isEqualTo(ErrorCode.FORBIDDEN_API);
        assertThat(result.rejection().message()).contains("java.net").contains("line 1");
    }

    @Test
    void forbiddenApiIsReportedEvenWithoutPublicClass() {
        assertThat(guard.check("class A { Thread t; }").rejection().code()).isEqualTo(ErrorCode.FORBIDDEN_API);
    }

    @Test
    void ignoresBlockedNamesInCommentsStringsAndTextBlocks() {
        String code = """
                /* Uses no Thread, no Runtime, no java.net. */
                public class Clean {
                    // System.exit(0) would be bad
                    static final String A = "new Thread() and System.exit";
                    static final char Q = '"';
                    static final String B = \"""
                        java.io.File and Unsafe
                        \""";
                    public static void solve(int[] a) {}
                }
                """;
        CodeGuard.Result result = guard.check(code);
        assertThat(result.ok()).isTrue();
        assertThat(result.className()).isEqualTo("Clean");
    }

    @Test
    void stripKeepsOffsetsAndNewlines() {
        String code = "a /* x\ny */ b // c\n\"s\\\"t\" 'q'";
        String stripped = CodeGuard.stripCommentsAndLiterals(code);
        assertThat(stripped).hasSameSizeAs(code);
        assertThat(stripped.chars().filter(ch -> ch == '\n').count()).isEqualTo(2);
        assertThat(stripped.replaceAll("\\s+", "")).isEqualTo("ab");
    }

    @Test
    void unicodeEscapesCannotHideForbiddenApis() {
        // \\u0054 is 'T': javac reads this as Thread
        String code = "public class Sneaky {\n    Object t = new \\u0054hread(() -> {});\n"
                + "    public static void solve(int[] a) {}\n}\n";
        CodeGuard.Result result = guard.check(code);
        assertThat(result.rejection().code()).isEqualTo(ErrorCode.FORBIDDEN_API);
        assertThat(result.rejection().message()).contains("Thread").contains("line 2");

        // An escaped quote cannot open a fake string literal to hide what follows.
        String quote = "public class Q {\n    String s = \\u0022\\u0022; Object r = Runtime.getRuntime();\n}\n";
        assertThat(guard.check(quote).rejection().code()).isEqualTo(ErrorCode.FORBIDDEN_API);

        // Multiple u's are allowed by the JLS.
        assertThat(guard.check("public class M { \\uuuu0053ystem.exit(0); }").rejection().code())
                .isEqualTo(ErrorCode.FORBIDDEN_API);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "Object pb = new \\u0050rocessBuilder(\"ls\");",
        "Object s = new java.\\u006eet.Socket();",
        "Object o = new \\u0046ileOutputStream(\"x\");",
    })
    void escapedForbiddenApisFromReviewAreRejected(String member) {
        String code = "public class Evil {\n    " + member + "\n    public static void solve(int[] a) {}\n}\n";
        CodeGuard.Result result = guard.check(code);
        assertThat(result.ok()).as(member).isFalse();
        assertThat(result.rejection().code()).isEqualTo(ErrorCode.FORBIDDEN_API);
    }

    @Test
    void translateUnicodeEscapesFollowsTheJls() {
        assertThat(CodeGuard.translateUnicodeEscapes("a\\u0041b")).isEqualTo("aAb");
        assertThat(CodeGuard.translateUnicodeEscapes("a\\uu0041b")).isEqualTo("aAb");
        // an even number of backslashes is an escaped backslash, not a unicode escape
        assertThat(CodeGuard.translateUnicodeEscapes("a\\\\u0041b")).isEqualTo("a\\\\u0041b");
        assertThat(CodeGuard.translateUnicodeEscapes("a\\\\\\u0041b")).isEqualTo("a\\\\Ab");
        // malformed escapes are left alone
        assertThat(CodeGuard.translateUnicodeEscapes("a\\u00zz")).isEqualTo("a\\u00zz");
        assertThat(CodeGuard.translateUnicodeEscapes("\\u")).isEqualTo("\\u");
        assertThat(CodeGuard.translateUnicodeEscapes("plain")).isEqualTo("plain");
    }

    @Test
    void legitimateUnicodeEscapesInStringsAreFine() {
        String code = "public class U {\n    static final String E = \"caf\\u00e9\";\n"
                + "    public static void solve(String s) {}\n}\n";
        CodeGuard.Result result = guard.check(code);
        assertThat(result.ok()).isTrue();
        assertThat(result.className()).isEqualTo("U");
    }
}
