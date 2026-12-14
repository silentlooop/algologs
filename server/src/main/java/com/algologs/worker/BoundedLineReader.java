package com.algologs.worker;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * Reads UTF-8 lines from the child JVM's stdout with hard limits, so untrusted output can never
 * exhaust the server's heap: a single line may be at most {@code maxLineBytes}, and the whole stream
 * at most {@code maxTotalBytes}. Going over either limit throws {@link LimitExceededException}; the
 * caller kills the child. (User code can reach the raw stdout file descriptor despite the harness's
 * {@code System.out} redirect, so the parent must not trust the stream's size.)
 */
final class BoundedLineReader {

    /** The output went over a limit; nothing more is read. */
    static final class LimitExceededException extends IOException {
        LimitExceededException(String message) {
            super(message);
        }
    }

    private final InputStream in;
    private final int maxLineBytes;
    private final long maxTotalBytes;
    private final ByteArrayOutputStream line = new ByteArrayOutputStream(256);
    private long total;

    BoundedLineReader(InputStream in, int maxLineBytes, long maxTotalBytes) {
        this.in = new BufferedInputStream(in);
        this.maxLineBytes = maxLineBytes;
        this.maxTotalBytes = maxTotalBytes;
    }

    /**
     * The next line without its terminator ({@code \n} or {@code \r\n}), or {@code null} at end of
     * stream. A final line without a newline is returned as is.
     */
    String readLine() throws IOException {
        line.reset();
        int b;
        while ((b = in.read()) != -1) {
            if (++total > maxTotalBytes) {
                throw new LimitExceededException("stdout exceeded " + maxTotalBytes + " bytes");
            }
            if (b == '\n') {
                return text();
            }
            if (line.size() >= maxLineBytes) {
                throw new LimitExceededException("stdout line exceeded " + maxLineBytes + " bytes");
            }
            line.write(b);
        }
        return line.size() == 0 ? null : text();
    }

    private String text() {
        String s = line.toString(StandardCharsets.UTF_8);
        return s.endsWith("\r") ? s.substring(0, s.length() - 1) : s;
    }
}
