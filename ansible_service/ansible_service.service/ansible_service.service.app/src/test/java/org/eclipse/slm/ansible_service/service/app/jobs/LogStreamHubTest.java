package org.eclipse.slm.ansible_service.service.app.jobs;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

class LogStreamHubTest {

    private static final Executor DIRECT = Runnable::run;

    private final List<LogStreamHub> hubs = new ArrayList<>();
    private final CountDownLatch release = new CountDownLatch(1);

    @AfterEach
    void tearDown() {
        release.countDown();
        hubs.forEach(LogStreamHub::destroy);
    }

    @SuppressWarnings("unchecked")
    private static Map<UUID, List<LogStreamHub.Subscriber>> subscribers(LogStreamHub hub) throws Exception {
        var f = LogStreamHub.class.getDeclaredField("subscribers");
        f.setAccessible(true);
        return (Map<UUID, List<LogStreamHub.Subscriber>>) f.get(hub);
    }

    private static List<SseEmitter> emitters(LogStreamHub hub, UUID id) throws Exception {
        var list = subscribers(hub).get(id);
        return list == null ? List.of() : list.stream().map(s -> s.emitter).toList();
    }

    private static void await(BooleanSupplier condition) throws InterruptedException {
        var deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("condition not met within 10s");
            }
            Thread.sleep(5);
        }
    }

    /** Records sent event names/data and completion instead of writing to a response. Thread safe. */
    static class RecordingEmitter extends SseEmitter {
        final List<String> sent = Collections.synchronizedList(new ArrayList<>());
        volatile boolean completed;

        RecordingEmitter(long timeout) {
            super(timeout);
        }

        @Override
        public void send(SseEventBuilder builder) throws IOException {
            if (completed) {
                throw new IllegalStateException("completed");
            }
            var text = new StringBuilder();
            builder.build().forEach(part -> text.append(part.getData()));
            sent.add(text.toString());
        }

        @Override
        public void complete() {
            completed = true;
        }

        List<String> logLines() {
            synchronized (sent) {
                return sent.stream().filter(s -> s.contains("event:log")).map(s -> s.replaceAll("(?s).*data:", "").strip())
                        .toList();
            }
        }

        String last() {
            synchronized (sent) {
                return sent.isEmpty() ? null : sent.get(sent.size() - 1);
            }
        }
    }

    /** Blocks every send until the test releases it (a client that does not read). */
    class BlockingEmitter extends RecordingEmitter {
        final CountDownLatch entered = new CountDownLatch(1);

        BlockingEmitter() {
            super(0L);
        }

        @Override
        public void send(SseEventBuilder builder) throws IOException {
            entered.countDown();
            try {
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("interrupted");
            }
            super.send(builder);
        }
    }

    /** Hands out the emitters of {@link #next} (or recording ones) and has a settable clock. */
    class TestHub extends LogStreamHub {
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        final ConcurrentLinkedQueue<Supplier<RecordingEmitter>> next = new ConcurrentLinkedQueue<>();

        TestHub(Executor executor, int capacity, Duration sendTimeout) {
            super(Duration.ofHours(6), executor, capacity, sendTimeout);
            hubs.add(this);
        }

        TestHub() {
            this(DIRECT, 1000, Duration.ofSeconds(30));
        }

        @Override
        SseEmitter createEmitter(long timeoutMs) {
            var supplier = next.poll();
            return supplier == null ? new RecordingEmitter(timeoutMs) : supplier.get();
        }

        @Override
        Instant now() {
            return now;
        }
    }

    // ---------------------------------------------------------------- basics (direct executor)

    @Test
    void subscribePublishCompleteRemovesEmitters() throws Exception {
        var hub = new TestHub();
        var id = UUID.randomUUID();
        var a = (RecordingEmitter) hub.subscribe(id);
        var b = (RecordingEmitter) hub.subscribe(id);
        assertThat(emitters(hub, id)).hasSize(2);

        hub.publish(id, "line");
        assertThat(emitters(hub, id)).hasSize(2);
        assertThat(a.logLines()).containsExactly("line");

        hub.complete(id, "SUCCESSFUL");
        assertThat(subscribers(hub)).doesNotContainKey(id);
        for (var emitter : List.of(a, b)) {
            assertThat(emitter.last()).contains("event:status").contains("SUCCESSFUL");
            assertThat(emitter.completed).isTrue();
        }
    }

    @Test
    void failingEmitterIsRemovedWithoutAffectingOthers() throws Exception {
        var hub = new TestHub();
        var id = UUID.randomUUID();
        hub.next.add(() -> new RecordingEmitter(0L) {
            @Override
            public void send(SseEventBuilder builder) throws IOException {
                throw new IOException("gone");
            }
        });
        var bad = hub.subscribe(id);
        var good = (RecordingEmitter) hub.subscribe(id);

        hub.publish(id, "line");

        assertThat(emitters(hub, id)).containsExactly(good).doesNotContain(bad);
        assertThat(good.logLines()).containsExactly("line");
    }

    @Test
    void failingEmitterDoesNotBreakComplete() throws Exception {
        var hub = new TestHub();
        var id = UUID.randomUUID();
        hub.next.add(() -> new RecordingEmitter(0L) {
            @Override
            public void send(SseEventBuilder builder) {
                throw new IllegalStateException("completed");
            }
        });
        hub.subscribe(id);
        var good = (RecordingEmitter) hub.subscribe(id);

        hub.complete(id, "FAILED");

        assertThat(subscribers(hub)).doesNotContainKey(id);
        assertThat(good.last()).contains("FAILED");
    }

    @Test
    void emitterTimeoutIsConfigurableAndDefaultsToSixHours() {
        var defaultHub = new LogStreamHub();
        var custom = new LogStreamHub(Duration.ofMinutes(5));
        hubs.add(defaultHub);
        hubs.add(custom);
        assertThat(defaultHub.subscribe(UUID.randomUUID()).getTimeout()).isEqualTo(Duration.ofHours(6).toMillis());
        assertThat(custom.subscribe(UUID.randomUUID()).getTimeout()).isEqualTo(Duration.ofMinutes(5).toMillis());
    }

    @Test
    void subscribeAfterCompletionSendsStatusAndCompletesImmediately() throws Exception {
        var hub = new TestHub();
        var id = UUID.randomUUID();
        var live = (RecordingEmitter) hub.subscribe(id);

        hub.complete(id, "SUCCESSFUL");
        var late = (RecordingEmitter) hub.subscribe(id);

        assertThat(live.completed).isTrue();
        assertThat(late.completed).isTrue();
        assertThat(late.sent).hasSize(1);
        assertThat(late.sent.get(0)).contains("status").contains("SUCCESSFUL");
        assertThat(subscribers(hub)).doesNotContainKey(id);
    }

    @Test
    void completedJobsAreForgottenAfterTenMinutes() throws Exception {
        var hub = new TestHub();
        var id = UUID.randomUUID();
        hub.complete(id, "FAILED");

        hub.now = hub.now.plus(Duration.ofMinutes(11));
        var late = (RecordingEmitter) hub.subscribe(id);

        assertThat(late.completed).isFalse();
        assertThat(late.sent).isEmpty();
        assertThat(emitters(hub, id)).containsExactly(late);
    }

    @Test
    void removedSubscribersDoNotLeaveEmptyLists() throws Exception {
        var hub = new TestHub();
        var id = UUID.randomUUID();
        var bad = (RecordingEmitter) hub.subscribe(id);
        bad.completed = true; // send fails

        hub.publish(id, "line");

        assertThat(subscribers(hub)).doesNotContainKey(id);
    }

    // ---------------------------------------------------------------- decoupling (real threads)

    private TestHub asyncHub(int capacity, Duration sendTimeout) {
        return new TestHub(null, capacity, sendTimeout);
    }

    @Test
    void blockedSubscriberDoesNotBlockPublish() throws Exception {
        var hub = asyncHub(20_000, Duration.ofSeconds(30));
        var id = UUID.randomUUID();
        var blocked = new BlockingEmitter();
        hub.next.add(() -> blocked);
        hub.subscribe(id);
        var good = (RecordingEmitter) hub.subscribe(id);
        var expected = new ArrayList<String>();
        for (var i = 0; i < 10_000; i++) {
            expected.add("line-" + i);
        }

        var start = System.nanoTime();
        expected.forEach(line -> hub.publish(id, line));
        var elapsed = Duration.ofNanos(System.nanoTime() - start);

        assertThat(blocked.entered.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(elapsed).isLessThan(Duration.ofSeconds(2));
        await(() -> good.logLines().size() == expected.size());
        assertThat(good.logLines()).containsExactlyElementsOf(expected);

        hub.complete(id, "SUCCESSFUL");
        await(() -> good.completed);
        assertThat(good.last()).contains("event:status").contains("SUCCESSFUL");
    }

    @Test
    void fullQueueDropsOnlyThatSubscriber() throws Exception {
        var hub = asyncHub(5, Duration.ofSeconds(30));
        var id = UUID.randomUUID();
        var blocked = new BlockingEmitter();
        hub.next.add(() -> blocked);
        hub.subscribe(id);
        var good = (RecordingEmitter) hub.subscribe(id);

        var expected = new ArrayList<String>();
        for (var i = 0; i < 50; i++) {
            var line = "line-" + i;
            expected.add(line);
            hub.publish(id, line);
            // keeps the good subscriber's queue short: only the blocked one fills up
            await(() -> good.logLines().size() == expected.size());
        }

        assertThat(emitters(hub, id)).containsExactly(good);
        assertThat(good.logLines()).containsExactlyElementsOf(expected);
        assertThat(good.completed).isFalse();

        // the dropped subscriber gets the 'dropped' status once its blocked send returns
        release.countDown();
        await(() -> blocked.completed);
        // not last(): the send that was blocked may still append its log line after the status
        assertThat(blocked.sent).anyMatch(s -> s.contains("event:status") && s.contains(LogStreamHub.DROPPED_STATUS));
        assertThat(blocked.logLines()).hasSizeLessThan(expected.size());

        hub.complete(id, "FAILED");
        await(() -> good.completed);
        assertThat(good.last()).contains("FAILED");
    }

    @Test
    void subscriberStuckInSendBeyondTimeoutIsDropped() throws Exception {
        var hub = asyncHub(1000, Duration.ofMillis(50));
        var id = UUID.randomUUID();
        var blocked = new BlockingEmitter();
        hub.next.add(() -> blocked);
        hub.subscribe(id);

        hub.publish(id, "first");
        assertThat(blocked.entered.await(5, TimeUnit.SECONDS)).isTrue();
        Thread.sleep(100);
        hub.publish(id, "second");

        assertThat(subscribers(hub)).doesNotContainKey(id);
    }

    @Test
    void completeFlushesQueuedLinesBeforeStatus() throws Exception {
        var hub = asyncHub(1000, Duration.ofSeconds(30));
        var id = UUID.randomUUID();
        var slow = new BlockingEmitter();
        hub.next.add(() -> slow);
        hub.subscribe(id);

        for (var i = 0; i < 10; i++) {
            hub.publish(id, "line-" + i);
        }
        assertThat(slow.entered.await(5, TimeUnit.SECONDS)).isTrue();
        hub.complete(id, "SUCCESSFUL"); // returns although the client is blocked
        release.countDown();

        await(() -> slow.completed);
        assertThat(slow.logLines()).hasSize(10).first().isEqualTo("line-0");
        assertThat(slow.last()).contains("event:status").contains("SUCCESSFUL");
    }
}
