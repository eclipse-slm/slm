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

    /** A frame of a scripted log stream. */
    static Frame out(String text) {
        return new Frame(StreamType.STDOUT, text.getBytes(StandardCharsets.UTF_8));
    }

    static Frame err(String text) {
        return new Frame(StreamType.STDERR, text.getBytes(StandardCharsets.UTF_8));
    }

    /** One scripted stream: its frames, then a failure ({@code fail}) or a normal end. */
    record Script(List<Frame> frames, boolean fail) { }

    /** Fake opener: the n-th opened stream replays {@code scripts.get(n)} (the last script for further streams). */
    static class FramesOpener implements FollowingLogStream.Opener {
        final List<Script> scripts;
        final AtomicInteger opened = new AtomicInteger();

        FramesOpener(Script... scripts) {
            this.scripts = List.of(scripts);
        }

        @Override
        public void open(ResultCallback<Frame> callback) {
            var script = this.scripts.get(Math.min(this.opened.getAndIncrement(), this.scripts.size() - 1));
            Thread.ofVirtual().start(() -> {
                callback.onStart(() -> { });
                script.frames().forEach(callback::onNext);
                if (script.fail()) {
                    callback.onError(new IOException("connection reset"));
                } else {
                    callback.onComplete();
                }
            });
        }
    }

    static List<Frame> outLines(List<String> lines) {
        return lines.stream().map(l -> out(l + "\n")).toList();
    }

    @Test
    void stderrInterleavedWithStdoutAcrossReconnectIsDeliveredOnceInOrder() throws Exception {
        var full = List.of(
                out("raw a\n"), err("warn 1\n"), out(event(1) + "\n"), err("warn 2\nwarn"), out("raw b\n"),
                err(" 3\n"), out(event(2) + "\n"), err("err tail"), out("out tail"));
        var opener = new FramesOpener(
                // broken after "raw b", with partial lines on both streams
                new Script(List.of(out("raw a\n"), err("warn 1\n"), out(event(1) + "\n"), err("warn 2\nwarn"),
                        out("raw b\n"), out("{\"event\":\"par")), true),
                new Script(full, false));
        var listener = new Recording();
        var probes = new AtomicInteger();

        var stream = stream(opener, () -> probes.incrementAndGet() == 1 ? ContainerStatus.RUNNING : ContainerStatus.EXITED,
                0, listener, Instant.now().plusSeconds(60));

        assertThat(stream.awaitEnd(Duration.ofSeconds(10))).isTrue();
        assertThat(stream.isComplete()).isTrue();
        assertThat(opener.opened).hasValue(2);
        // trailing partial lines are flushed in output order: stderr's started before stdout's
        assertThat(listener.calls).containsExactly("line:raw a", "line:warn 1", "line:out 1", "event:1",
                "line:warn 2", "line:raw b", "line:warn 3", "line:out 2", "event:2", "line:err tail",
                "line:out tail");
    }

    @Test
    void replayThatNoLongerStartsAtTheBeginningIsDetectedAsTruncated() throws Exception {
        // 1st stream: raw 1, e1, raw 2, e2, e3 (broken); the 2nd stream's replay starts at e2 (older output rotated
        // away), so raw lines can no longer be matched by position
        var opener = new FramesOpener(
                new Script(outLines(OUTPUT.subList(0, 5)), true),
                new Script(outLines(OUTPUT.subList(3, OUTPUT.size())), false));
        var listener = new Recording();
        var probes = new AtomicInteger();

        var stream = stream(opener, () -> probes.incrementAndGet() == 1 ? ContainerStatus.RUNNING : ContainerStatus.EXITED,
                0, listener, Instant.now().plusSeconds(60));

        assertThat(stream.awaitEnd(Duration.ofSeconds(10))).isTrue();
        assertThat(stream.isComplete()).isFalse();
        assertThat(listener.calls).containsExactly(
                "line:raw 1", "line:out 1", "event:1", "line:raw 2", "line:out 2", "event:2", "line:out 3", "event:3",
                "line:out 4", "event:4", "line:out 5", "event:5");
    }

    @Test
    void replayStartingWithFirstCounterIsNotTruncated() throws Exception {
        // the 1st stream broke before any event: the baseline is taken from the first stream with events
        var opener = new FramesOpener(
                new Script(outLines(OUTPUT.subList(0, 1)), true),
                new Script(outLines(OUTPUT.subList(0, 4)), true),
                new Script(outLines(OUTPUT), false));
        var listener = new Recording();
        var probes = new AtomicInteger();

        var stream = stream(opener, () -> probes.incrementAndGet() < 3 ? ContainerStatus.RUNNING : ContainerStatus.EXITED,
                0, listener, Instant.now().plusSeconds(60));

        assertThat(stream.awaitEnd(Duration.ofSeconds(10))).isTrue();
        assertThat(stream.isComplete()).isTrue();
        assertThat(listener.calls).containsExactlyElementsOf(EXPECTED);
    }

    @Test
    void countersNearIntegerMaxValueDoNotAllocateHugeTrackingStructures() throws Exception {
        var lines = List.of(event(Integer.MAX_VALUE - 1), event(Integer.MAX_VALUE));
        var opener = new FramesOpener(
                new Script(outLines(lines.subList(0, 1)), true),
                new Script(outLines(lines), false));
        var listener = new Recording();
        var probes = new AtomicInteger();

        var started = System.nanoTime();
        var stream = stream(opener, () -> probes.incrementAndGet() == 1 ? ContainerStatus.RUNNING : ContainerStatus.EXITED,
                0, listener, Instant.now().plusSeconds(60));

        assertThat(stream.awaitEnd(Duration.ofSeconds(10))).isTrue();
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(5));
        assertThat(stream.isComplete()).isTrue();
        assertThat(listener.calls).containsExactly("line:out " + (Integer.MAX_VALUE - 1),
                "event:" + (Integer.MAX_VALUE - 1), "line:out " + Integer.MAX_VALUE, "event:" + Integer.MAX_VALUE);
    }

    @Test
    void deliveredCountersAreDeduplicatedWithGapsAndOutOfOrder() {
        var counters = new FollowingLogStream.DeliveredCounters(0, 4);

        assertThat(counters.add(1)).isTrue();
        assertThat(counters.add(1)).isFalse();
        assertThat(counters.add(3)).isTrue();  // gap at 2
        assertThat(counters.add(2)).isTrue();  // out of order
        assertThat(counters.add(3)).isFalse();
        assertThat(counters.add(Integer.MAX_VALUE)).isTrue();
        assertThat(counters.add(Integer.MAX_VALUE)).isFalse();
        assertThat(counters.add(0)).isFalse();
        assertThat(counters.add(-1)).isFalse();
        assertThat(counters.pendingSize()).isEqualTo(1);
    }

    @Test
    void deliveredCountersStayBoundedWithPermanentGaps() {
        var counters = new FollowingLogStream.DeliveredCounters(0, 4);

        for (int c = 2; c <= 2_000_000; c += 2) { // every odd counter is missing
            assertThat(counters.add(c)).isTrue();
            assertThat(counters.pendingSize()).isLessThanOrEqualTo(4);
        }
        // recent counters are still de-duplicated
        assertThat(counters.add(2_000_000)).isFalse();
        assertThat(counters.add(1_999_998)).isFalse();
    }

    @Test
    void deliveredCountersSkipCountersUpToLastCounter() {
        var counters = new FollowingLogStream.DeliveredCounters(5, 4);

        assertThat(counters.add(5)).isFalse();
        assertThat(counters.add(6)).isTrue();
    }
}
