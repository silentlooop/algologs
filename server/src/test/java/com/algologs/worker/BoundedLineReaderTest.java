package com.algologs.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class BoundedLineReaderTest {

    private static BoundedLineReader reader(String text, int maxLine, long maxTotal) {
        return new BoundedLineReader(
                new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)), maxLine, maxTotal);
    }

    @Test
    void readsLinesLikeReadLine() throws IOException {
        BoundedLineReader r = reader("{\"type\":\"START\"}\r\nµ-line\n\nlast", 100, 1000);
        assertThat(r.readLine()).isEqualTo("{\"type\":\"START\"}");
        assertThat(r.readLine()).isEqualTo("µ-line");
        assertThat(r.readLine()).isEmpty();
        assertThat(r.readLine()).isEqualTo("last");
        assertThat(r.readLine()).isNull();
    }

    @Test
    void lineAtTheLimitIsAccepted() throws IOException {
        assertThat(reader("x".repeat(10) + "\n", 10, 1000).readLine()).hasSize(10);
    }

    @Test
    void tooLongLineThrows() {
        assertThatThrownBy(() -> reader("x".repeat(11) + "\n", 10, 1000).readLine())
                .isInstanceOf(BoundedLineReader.LimitExceededException.class)
                .hasMessageContaining("line");
    }

    @Test
    void tooMuchOutputInShortLinesThrows() throws IOException {
        BoundedLineReader r = reader("abc\n".repeat(10), 10, 20);
        for (int i = 0; i < 5; i++) {
            assertThat(r.readLine()).isEqualTo("abc");
        }
        assertThatThrownBy(r::readLine).isInstanceOf(BoundedLineReader.LimitExceededException.class);
    }

    @Test
    void endlessStreamWithoutNewlineStopsAtTheLimit() {
        InputStream endless = new InputStream() {
            @Override
            public int read() {
                return 'x';
            }
        };
        BoundedLineReader r = new BoundedLineReader(endless, 64 * 1024, Long.MAX_VALUE);
        assertThatThrownBy(r::readLine).isInstanceOf(BoundedLineReader.LimitExceededException.class);
    }
}
