package com.algologs.service;

import com.algologs.worker.ErrorCode;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Static pre-compile check of submitted code: finds the public class name ({@code NO_PUBLIC_CLASS}
 * when there is none) and rejects references to blocked APIs ({@code FORBIDDEN_API}).
 *
 * <p>Comments, string literals, text blocks and char literals are blanked out before matching, so a
 * comment such as {@code // no Thread here} is not a hit, and line numbers stay correct.
 *
 * <p><b>Note: this is NOT a complete sandbox.</b> A textual check can always be bypassed by a
 * determined user (e.g. unicode escapes or APIs that are not on the list). It is one layer of defense
 * in depth; the real protection is the child JVM's isolation: its own process with heap/stack limits,
 * a hard kill on the job budget, a fresh temp dir, a minimal environment and a non-root user.
 */
@Component
public class CodeGuard {

    /** {@code public class X} (optionally {@code final}/{@code abstract}/... before {@code class}). */
    private static final Pattern PUBLIC_CLASS = Pattern.compile(
            "\\bpublic\\s+(?:(?:final|abstract|static|strictfp|sealed|non-sealed)\\s+)*class\\s+([A-Za-z_$][\\w$]*)");

    /** A blocked API: the name shown to the user and the pattern matched against stripped code. */
    record Rule(String api, Pattern pattern) {
        static Rule of(String api, String regex) {
            return new Rule(api, Pattern.compile(regex));
        }
    }

    /**
     * The spec's list, plus a few obvious bypasses of it (reflection by name, process handles, other
     * file and file-descriptor classes such as {@code new FileWriter(FileDescriptor.out)}).
     */
    static final List<Rule> RULES = List.of(
            Rule.of("java.net", "\\bjava\\s*\\.\\s*net\\b"),
            Rule.of("java.nio.file", "\\bjava\\s*\\.\\s*nio\\s*\\.\\s*file\\b"),
            Rule.of("java.io.File", "\\bjava\\s*\\.\\s*io\\s*\\.\\s*File\\b"),
            Rule.of("File", "\\bFile\\b"),
            Rule.of("FileInputStream", "\\bFileInputStream\\b"),
            Rule.of("FileOutputStream", "\\bFileOutputStream\\b"),
            Rule.of("FileDescriptor", "\\bFileDescriptor\\b"),
            Rule.of("FileWriter", "\\bFileWriter\\b"),
            Rule.of("FileReader", "\\bFileReader\\b"),
            Rule.of("RandomAccessFile", "\\bRandomAccessFile\\b"),
            Rule.of("ProcessBuilder", "\\bProcessBuilder\\b"),
            Rule.of("ProcessHandle", "\\bProcessHandle\\b"),
            Rule.of("Runtime", "\\bRuntime\\b"),
            Rule.of("System.exit", "\\bSystem\\s*\\.\\s*exit\\b"),
            Rule.of("Thread", "\\bThread\\b"),
            Rule.of("ExecutorService", "\\bExecutorService\\b"),
            Rule.of("java.lang.reflect", "\\bjava\\s*\\.\\s*lang\\s*\\.\\s*reflect\\b"),
            Rule.of("Class.forName", "\\bforName\\s*\\("),
            Rule.of("MethodHandles", "\\bMethodHandles?\\b"),
            Rule.of("ClassLoader", "ClassLoader\\b"),
            Rule.of("Unsafe", "\\bUnsafe\\b"),
            Rule.of("sun.", "\\bsun\\s*\\."),
            Rule.of("jdk.internal", "\\bjdk\\s*\\.\\s*internal\\b"));

    /** Why the code was rejected; {@code code} is {@link ErrorCode#NO_PUBLIC_CLASS} or {@link ErrorCode#FORBIDDEN_API}. */
    public record Rejection(ErrorCode code, String message) {}

    /** Outcome of {@link #check}: either a class name or a rejection. */
    public record Result(String className, Rejection rejection) {
        public boolean ok() {
            return rejection == null;
        }
    }

    /** Runs every static check. Forbidden APIs are reported before a missing public class. */
    public Result check(String code) {
        // javac translates unicode escapes before anything else, so check the translated text.
        String stripped = stripCommentsAndLiterals(translateUnicodeEscapes(code == null ? "" : code));
        Optional<Rejection> forbidden = findForbidden(stripped);
        if (forbidden.isPresent()) {
            return new Result(null, forbidden.get());
        }
        Optional<String> className = className(stripped);
        if (className.isEmpty()) {
            return new Result(null, new Rejection(
                    ErrorCode.NO_PUBLIC_CLASS,
                    "No public class found. Declare your code as `public class YourName { ... }`."));
        }
        return new Result(className.get(), null);
    }

    /** The first {@code public class} name in already stripped code. */
    static Optional<String> className(String stripped) {
        Matcher m = PUBLIC_CLASS.matcher(stripped);
        return m.find() ? Optional.of(m.group(1)) : Optional.empty();
    }

    private static Optional<Rejection> findForbidden(String stripped) {
        Rule first = null;
        int firstAt = Integer.MAX_VALUE;
        for (Rule rule : RULES) {
            Matcher m = rule.pattern().matcher(stripped);
            if (m.find() && m.start() < firstAt) {
                first = rule;
                firstAt = m.start();
            }
        }
        if (first == null) {
            return Optional.empty();
        }
        int line = 1;
        for (int i = 0; i < firstAt; i++) {
            if (stripped.charAt(i) == '\n') {
                line++;
            }
        }
        return Optional.of(new Rejection(
                ErrorCode.FORBIDDEN_API,
                "Forbidden API `" + first.api() + "` used on line " + line
                        + ". File, network, process, thread, reflection and JVM-internal APIs are not allowed."));
    }

    /**
     * Applies Java's unicode-escape translation (JLS 3.3): {@code \\uXXXX} (any number of {@code u}s)
     * preceded by an even number of backslashes becomes that char, anywhere in the source, so
     * {@code \\u0054hread} cannot hide {@code Thread}. Malformed escapes are left as they are (javac
     * rejects them). Line numbers can shift only if an escape encodes a line break.
     */
    static String translateUnicodeEscapes(String code) {
        if (code.indexOf("\\u") < 0) {
            return code;
        }
        StringBuilder out = new StringBuilder(code.length());
        int n = code.length();
        int i = 0;
        while (i < n) {
            char c = code.charAt(i);
            if (c != '\\') {
                out.append(c);
                i++;
                continue;
            }
            int run = 0;
            while (i + run < n && code.charAt(i + run) == '\\') {
                run++;
            }
            int u = i + run;
            if (run % 2 == 1 && u < n && code.charAt(u) == 'u') {
                // copy the escaped backslashes, then decode the escape that follows the last one
                out.append(code, i, i + run - 1);
                int hex = u;
                while (hex < n && code.charAt(hex) == 'u') {
                    hex++;
                }
                if (hex + 4 <= n && isHex(code, hex)) {
                    out.append((char) Integer.parseInt(code.substring(hex, hex + 4), 16));
                    i = hex + 4;
                } else {
                    out.append(code, i + run - 1, hex);
                    i = hex;
                }
            } else {
                out.append(code, i, u);
                i = u;
            }
        }
        return out.toString();
    }

    private static boolean isHex(String s, int from) {
        for (int k = from; k < from + 4; k++) {
            if (Character.digit(s.charAt(k), 16) < 0) {
                return false;
            }
        }
        return true;
    }

    /**
     * Replaces comments, string/char literals and text blocks with spaces (newlines are kept, so
     * offsets and line numbers are unchanged).
     */
    static String stripCommentsAndLiterals(String code) {
        StringBuilder out = new StringBuilder(code.length());
        int n = code.length();
        int i = 0;
        while (i < n) {
            char c = code.charAt(i);
            char next = i + 1 < n ? code.charAt(i + 1) : '\0';
            if (c == '/' && next == '/') {
                while (i < n && code.charAt(i) != '\n') {
                    out.append(' ');
                    i++;
                }
            } else if (c == '/' && next == '*') {
                int end = code.indexOf("*/", i + 2);
                end = end < 0 ? n : end + 2;
                blank(code, i, end, out);
                i = end;
            } else if (c == '"' && code.startsWith("\"\"\"", i)) {
                int end = findTextBlockEnd(code, i + 3);
                blank(code, i, end, out);
                i = end;
            } else if (c == '"' || c == '\'') {
                int end = findQuoteEnd(code, i + 1, c);
                blank(code, i, end, out);
                i = end;
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }

    private static int findTextBlockEnd(String code, int from) {
        int i = from;
        while (i < code.length()) {
            if (code.charAt(i) == '\\') {
                i += 2;
            } else if (code.startsWith("\"\"\"", i)) {
                return i + 3;
            } else {
                i++;
            }
        }
        return code.length();
    }

    /** End (exclusive) of a string or char literal; stops at a newline for unterminated literals. */
    private static int findQuoteEnd(String code, int from, char quote) {
        int i = from;
        while (i < code.length()) {
            char c = code.charAt(i);
            if (c == '\\') {
                i += 2;
            } else if (c == quote) {
                return i + 1;
            } else if (c == '\n') {
                return i;
            } else {
                i++;
            }
        }
        return code.length();
    }

    private static void blank(String code, int from, int to, StringBuilder out) {
        for (int i = from; i < Math.min(to, code.length()); i++) {
            out.append(code.charAt(i) == '\n' ? '\n' : ' ');
        }
    }
}
