package org.eclipse.slm.ansible_service.service.app.launcher;

import com.github.dockerjava.api.async.ResultCallback;
import com.github.dockerjava.api.model.Frame;
import com.github.dockerjava.api.model.StreamType;
import org.eclipse.slm.ansible_service.service.app.launcher.FollowingLogStream.ContainerStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntFunction;

import static org.assertj.core.api.Assertions.assertThat;

/** Reconnect and de-duplication logic of {@link FollowingLogStream} with scripted (fake) log streams. */
class DockerJobContainerLauncherLogStreamTest {

    /** The container's complete output; replayed from the beginning by every (re-)opened stream. */
    static final List<String> OUTPUT = List.of(
            "raw 1",
            event(1),
            "raw 2",
            event(2),
            event(3),
            "raw 2", // identical raw lines are still distinct lines
            event(4),
            "raw 3",
            event(5));

    static String event(int counter) {
        return "{\"event\":\"e" + counter + "\",\"counter\":" + counter + ",\"stdout\":\"out " + counter + "\"}";
    }

    /** What a listener must see for {@link #OUTPUT} when re-attached with {@code lastCounter == 0}. */
    static final List<String> EXPECTED = List.of(
            "line:raw 1", "line:out 1", "event:1", "line:raw 2", "line:out 2", "event:2", "line:out 3", "event:3",
            "line:raw 2", "line:out 4", "event:4", "line:raw 3", "line:out 5", "event:5");

    static class Recording implements JobListener {
        final List<String> calls = new CopyOnWriteArrayList<>();
        public void onLogLine(String line) { calls.add("line:" + line); }
        public void onEvent(RunnerEvent event) { calls.add("event:" + event.counter()); }
    }

    /**
     * Fake log stream opener: the n-th opened stream (0-based) delivers the first {@code linesPerStream(n)} lines of
     * {@link #OUTPUT} (split into odd frames, on its own thread) and then fails, or completes if it delivered all.
     */
    static class ScriptedOpener implements FollowingLogStream.Opener {
        final IntFunction<Integer> linesPerStream;
        final boolean failInsteadOfComplete;
        final AtomicInteger opened = new AtomicInteger();
        final List<Thread> threads = new CopyOnWriteArrayList<>();

        ScriptedOpener(IntFunction<Integer> linesPerStream, boolean failInsteadOfComplete) {
            this.linesPerStream = linesPerStream;
            this.failInsteadOfComplete = failInsteadOfComplete;
        }

        @Override
        public void open(ResultCallback<Frame> callback) {
            var n = this.opened.getAndIncrement();
            var lines = Math.min(this.linesPerStream.apply(n), OUTPUT.size());
            var thread = Thread.ofVirtual().start(() -> {
                callback.onStart(() -> { });
                var text = new StringBuilder();
                for (int i = 0; i < lines; i++) {
                    text.append(OUTPUT.get(i)).append('\n');
                }
                if (lines < OUTPUT.size()) {
                    text.append("{\"event\":\"partial"); // a line cut off by the broken connection
                }
                var bytes = text.toString().getBytes(StandardCharsets.UTF_8);
                for (int i = 0; i < bytes.length; i += 7) {
                    var chunk = java.util.Arrays.copyOfRange(bytes, i, Math.min(i + 7, bytes.length));
                    callback.onNext(new Frame(StreamType.STDOUT, chunk));
                }
                if (lines < OUTPUT.size() && this.failInsteadOfComplete) {
                    callback.onError(new IOException("connection reset"));
                } else {
                    callback.onComplete();
                }
            });
            this.threads.add(thread);
        }
    }

    final List<FollowingLogStream> streams = new ArrayList<>();

    FollowingLogStream stream(FollowingLogStream.Opener opener, FollowingLogStream.StatusProbe probe, int lastCounter,
                              JobListener listener, Instant deadline) {
        var stream = new FollowingLogStream("c1", opener, probe, deadline, new RunnerEventParser(), lastCounter,
                listener, 1024, Duration.ofMillis(10));
        this.streams.add(stream);
        stream.start();
        return stream;
    }

    @AfterEach
    void closeStreams() {
        this.streams.forEach(FollowingLogStream::close);
    }

    @Test
    void deliversEverythingOnceWithoutReconnect() throws Exception {
        var opener = new ScriptedOpener(n -> OUTPUT.size(), true);
        var listener = new Recording();

        var stream = stream(opener, () -> ContainerStatus.EXITED, 0, listener, Instant.now().plusSeconds(60));

        assertThat(stream.awaitEnd(Duration.ofSeconds(10))).isTrue();
        assertThat(stream.isComplete()).isTrue();
        assertThat(opener.opened).hasValue(1);
        assertThat(listener.calls).containsExactlyElementsOf(EXPECTED);
    }

    @Test
    void reopensFailedStreamWithoutDuplicatesOrLoss() throws Exception {
        // 1st stream breaks after 3 lines, 2nd after 6, 3rd delivers everything
        var opener = new ScriptedOpener(n -> 3 * (n + 1), true);
        var listener = new Recording();
        var probes = new AtomicInteger();

        var stream = stream(opener, () -> probes.incrementAndGet() < 3 ? ContainerStatus.RUNNING : ContainerStatus.EXITED,
                0, listener, Instant.now().plusSeconds(60));

        assertThat(stream.awaitEnd(Duration.ofSeconds(10))).isTrue();
        assertThat(stream.isComplete()).isTrue();
        assertThat(opener.opened).hasValue(3);
        assertThat(listener.calls).containsExactlyElementsOf(EXPECTED);
    }

    @Test
    void reopensStreamThatCompletedWhileContainerStillRuns() throws Exception {
        var opener = new ScriptedOpener(n -> n == 0 ? 4 : OUTPUT.size(), false);
        var listener = new Recording();
        var probes = new AtomicInteger();

        var stream = stream(opener, () -> probes.incrementAndGet() == 1 ? ContainerStatus.RUNNING : ContainerStatus.EXITED,
                0, listener, Instant.now().plusSeconds(60));

        assertThat(stream.awaitEnd(Duration.ofSeconds(10))).isTrue();
        assertThat(stream.isComplete()).isTrue();
        assertThat(opener.opened).hasValue(2);
        assertThat(listener.calls).containsExactlyElementsOf(EXPECTED);
    }

    @Test
    void reattachSkipsSeenEventsAndRawLinesAcrossReconnects() throws Exception {
        var opener = new ScriptedOpener(n -> n == 0 ? 5 : OUTPUT.size(), true);
        var listener = new Recording();

        var stream = stream(opener, () -> ContainerStatus.RUNNING, 2, listener, Instant.now().plusSeconds(60));

        // container keeps "running": the complete second stream ends normally, so it is re-opened again until closed
        var until = Instant.now().plusSeconds(10);
        while (opener.opened.get() < 3 && Instant.now().isBefore(until)) {
            Thread.sleep(10);
        }
        stream.close();
        assertThat(listener.calls).containsExactly("line:out 3", "event:3", "line:out 4", "event:4", "line:out 5",
                "event:5");
        assertThat(stream.isComplete()).isFalse();
    }

    @Test
    void opensFailingWithExceptionAreRetried() throws Exception {
        var failures = new AtomicInteger();
        var delegate = new ScriptedOpener(n -> OUTPUT.size(), true);
        FollowingLogStream.Opener opener = callback -> {
            if (failures.incrementAndGet() <= 2) {
                throw new IllegalStateException("docker unreachable");
            }
            delegate.open(callback);
        };
        var listener = new Recording();

        var stream = stream(opener, () -> ContainerStatus.UNKNOWN, 0, listener, Instant.now().plusSeconds(60));

        // UNKNOWN after a complete stream is retried as well; the third open succeeds and delivers everything
        var until = Instant.now().plusSeconds(10);
        while (listener.calls.size() < EXPECTED.size() && Instant.now().isBefore(until)) {
            Thread.sleep(10);
        }
        stream.close();
        assertThat(listener.calls).containsExactlyElementsOf(EXPECTED);
    }

    @Test
    void givesUpAfterRetriesOnceContainerExitedAndMarksIncomplete() throws Exception {
        var opener = new ScriptedOpener(n -> 3, true); // always breaks after 3 lines
        var listener = new Recording();

        var stream = stream(opener, () -> ContainerStatus.EXITED, 0, listener, Instant.now().plusSeconds(60));

        assertThat(stream.awaitEnd(Duration.ofSeconds(10))).isTrue();
        assertThat(stream.isComplete()).isFalse();
        assertThat(opener.opened.get()).isEqualTo(1 + FollowingLogStream.MAX_RETRIES_AFTER_EXIT);
        assertThat(listener.calls).containsExactlyElementsOf(EXPECTED.subList(0, 4));
    }

    @Test
    void givesUpWhenContainerIsGone() throws Exception {
        var opener = new ScriptedOpener(n -> 3, true);
        var listener = new Recording();

        var stream = stream(opener, () -> ContainerStatus.GONE, 0, listener, Instant.now().plusSeconds(60));

        assertThat(stream.awaitEnd(Duration.ofSeconds(10))).isTrue();
        assertThat(stream.isComplete()).isFalse();
        assertThat(opener.opened).hasValue(1);
    }

    @Test
    void retriesWhileRunningOnlyUntilDeadline() throws Exception {
        var opener = new ScriptedOpener(n -> 3, true);
        var listener = new Recording();

        var stream = stream(opener, () -> ContainerStatus.RUNNING, 0, listener, Instant.now().plusMillis(300));

        assertThat(stream.awaitEnd(Duration.ofSeconds(20))).isTrue();
        assertThat(stream.isComplete()).isFalse();
        assertThat(listener.calls).containsExactlyElementsOf(EXPECTED.subList(0, 4));
    }

    @Test
    void noCallbacksAfterClose() throws Exception {
        var opener = new ScriptedOpener(n -> 3, true);
        var calls = new AtomicInteger();
        var listener = new JobListener() {
            public void onLogLine(String line) { calls.incrementAndGet(); }
            public void onEvent(RunnerEvent event) { calls.incrementAndGet(); }
        };

        var stream = stream(opener, () -> ContainerStatus.RUNNING, 0, listener, Instant.now().plusSeconds(60));
        Thread.sleep(200);
        stream.close();
        var afterClose = calls.get();
        var openedAfterClose = opener.opened.get();
        Thread.sleep(200);

        assertThat(calls.get()).isEqualTo(afterClose);
        assertThat(opener.opened.get()).isEqualTo(openedAfterClose);
        assertThat(stream.awaitEnd(Duration.ofSeconds(1))).isTrue();
        assertThat(stream.isComplete()).isFalse();
    }

    @Test
    void listenerErrorsDoNotStopStreaming() throws Exception {
        var opener = new ScriptedOpener(n -> OUTPUT.size(), true);
        var listener = new Recording() {
            @Override
            public void onEvent(RunnerEvent event) {
                super.onEvent(event);
                if (event.counter() == 2) {
                    throw new AssertionError("not a RuntimeException");
                }
            }
        };

        var stream = stream(opener, () -> ContainerStatus.EXITED, 0, listener, Instant.now().plusSeconds(60));

        assertThat(stream.awaitEnd(Duration.ofSeconds(10))).isTrue();
        assertThat(stream.isComplete()).isTrue();
        assertThat(listener.calls).containsExactlyElementsOf(EXPECTED);
    }
}
