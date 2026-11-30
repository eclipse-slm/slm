package org.eclipse.slm.ansible_service.service.app.launcher;

import com.github.dockerjava.api.model.Frame;
import com.github.dockerjava.api.model.StreamType;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class LineCallbackTest {

    final List<String> lines = new ArrayList<>();

    static Frame stdout(String text) {
        return new Frame(StreamType.STDOUT, text.getBytes(StandardCharsets.UTF_8));
    }

    static Frame stdout(byte[] bytes) {
        return new Frame(StreamType.STDOUT, bytes);
    }

    @Test
    void reassemblesLinesAcrossFrames() {
        var cb = new DockerJobContainerLauncher.LineCallback(this.lines::add, 1024);

        cb.onNext(stdout("first li"));
        cb.onNext(stdout("ne\nsecond\r\nthi"));
        cb.onNext(stdout("rd"));
        cb.onComplete();

        assertThat(this.lines).containsExactly("first line", "second", "third");
    }

    @Test
    void decodesMultiByteCharactersSplitAcrossFrames() {
        var cb = new DockerJobContainerLauncher.LineCallback(this.lines::add, 1024);
        var bytes = "grüße\n".getBytes(StandardCharsets.UTF_8);

        cb.onNext(stdout(Arrays.copyOfRange(bytes, 0, 3)));
        cb.onNext(stdout(Arrays.copyOfRange(bytes, 3, bytes.length)));

        assertThat(this.lines).containsExactly("grüße");
    }

    @Test
    void keepsStdoutAndStderrLinesApart() {
        var cb = new DockerJobContainerLauncher.LineCallback(this.lines::add, 1024);

        cb.onNext(stdout("{\"a\":"));
        cb.onNext(new Frame(StreamType.STDERR, "warning\n".getBytes(StandardCharsets.UTF_8)));
        cb.onNext(stdout("1}\n"));

        assertThat(this.lines).containsExactly("warning", "{\"a\":1}");
    }

    @Test
    void truncatesOverlongLines() {
        var cb = new DockerJobContainerLauncher.LineCallback(this.lines::add, 10);

        cb.onNext(stdout("0123456"));
        cb.onNext(stdout("789abcdef\nshort\n"));

        assertThat(this.lines).containsExactly("0123456789", "short");
    }

    @Test
    void defaultLineLimitIsEightMegabytes() {
        assertThat(DockerJobContainerLauncher.MAX_LINE_BYTES).isEqualTo(8 * 1024 * 1024);
        var cb = new DockerJobContainerLauncher.LineCallback(this.lines::add, DockerJobContainerLauncher.MAX_LINE_BYTES);
        var chunk = new byte[1024 * 1024];
        Arrays.fill(chunk, (byte) 'x');

        for (int i = 0; i < 9; i++) {
            cb.onNext(stdout(chunk));
        }
        cb.onNext(stdout("\n"));

        assertThat(this.lines).hasSize(1);
        assertThat(this.lines.get(0)).hasSize(8 * 1024 * 1024);
    }

    @Test
    void consumerExceptionsDoNotStopStreaming() {
        var cb = new DockerJobContainerLauncher.LineCallback(line -> {
            if (line.equals("bad")) {
                throw new IllegalStateException("boom");
            }
            this.lines.add(line);
        }, 1024);

        cb.onNext(stdout("bad\ngood\n"));

        assertThat(this.lines).containsExactly("good");
    }

    @Test
    void deliversNothingAfterClose() throws Exception {
        var cb = new DockerJobContainerLauncher.LineCallback(this.lines::add, 1024);

        cb.onNext(stdout("before\nrest"));
        cb.close();
        cb.onNext(stdout("after\n"));
        cb.onComplete();

        assertThat(this.lines).containsExactly("before");
    }

    @Test
    void closesConnectionThatStartsAfterClose() {
        var cb = new DockerJobContainerLauncher.LineCallback(this.lines::add, 1024);
        var connectionClosed = new java.util.concurrent.atomic.AtomicBoolean();

        cb.close();
        cb.onStart(() -> connectionClosed.set(true));

        assertThat(connectionClosed).isTrue();
    }

    @Test
    void flushesTrailingPartialLinesInOutputOrder() {
        var cb = new DockerJobContainerLauncher.LineCallback(this.lines::add, 1024);

        cb.onNext(new Frame(StreamType.STDERR, "err\nerr tail".getBytes(StandardCharsets.UTF_8)));
        cb.onNext(stdout("out tail"));
        cb.onComplete();

        assertThat(this.lines).containsExactly("err", "err tail", "out tail");
    }
}
