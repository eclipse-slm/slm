package org.eclipse.slm.ansible_service.service.app.jobs;

import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class LogStreamHubTest {

    @SuppressWarnings("unchecked")
    private static Map<UUID, List<SseEmitter>> emitters(LogStreamHub hub) throws Exception {
        var f = LogStreamHub.class.getDeclaredField("emitters");
        f.setAccessible(true);
        return (Map<UUID, List<SseEmitter>>) f.get(hub);
    }

    @Test
    void subscribePublishCompleteRemovesEmitters() throws Exception {
        var hub = new LogStreamHub();
        var id = UUID.randomUUID();
        hub.subscribe(id);
        hub.subscribe(id);
        assertThat(emitters(hub).get(id)).hasSize(2);

        hub.publish(id, "line");
        assertThat(emitters(hub).get(id)).hasSize(2);

        hub.complete(id, "SUCCESSFUL");
        assertThat(emitters(hub)).doesNotContainKey(id);
    }

    @Test
    void failingEmitterIsRemovedWithoutAffectingOthers() throws Exception {
        var hub = new LogStreamHub();
        var id = UUID.randomUUID();
        var good = hub.subscribe(id);
        var bad = new SseEmitter() {
            @Override
            public void send(SseEventBuilder builder) throws IOException {
                throw new IOException("gone");
            }
        };
        emitters(hub).get(id).add(0, bad);

        hub.publish(id, "line");

        assertThat(emitters(hub).get(id)).containsExactly(good);
    }

    @Test
    void failingEmitterDoesNotBreakComplete() throws Exception {
        var hub = new LogStreamHub();
        var id = UUID.randomUUID();
        var bad = new SseEmitter() {
            @Override
            public void send(SseEventBuilder builder) {
                throw new IllegalStateException("completed");
            }
        };
        hub.subscribe(id);
        emitters(hub).get(id).add(0, bad);

        hub.complete(id, "FAILED");

        assertThat(emitters(hub)).doesNotContainKey(id);
    }

    /** Records sent event names/data and completion instead of writing to a response. */
    static class RecordingEmitter extends SseEmitter {
        final List<String> sent = new ArrayList<>();
        boolean completed;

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
    }

    static class TestHub extends LogStreamHub {
        Instant now = Instant.parse("2026-01-01T00:00:00Z");

        TestHub(Duration timeout) {
            super(timeout);
        }

        @Override
        SseEmitter createEmitter(long timeoutMs) {
            return new RecordingEmitter(timeoutMs);
        }

        @Override
        Instant now() {
            return now;
        }
    }

    @Test
    void emitterTimeoutIsConfigurableAndDefaultsToSixHours() {
        assertThat(new LogStreamHub().subscribe(UUID.randomUUID()).getTimeout()).isEqualTo(Duration.ofHours(6).toMillis());
        assertThat(new LogStreamHub(Duration.ofMinutes(5)).subscribe(UUID.randomUUID()).getTimeout())
                .isEqualTo(Duration.ofMinutes(5).toMillis());
    }

    @Test
    void subscribeAfterCompletionSendsStatusAndCompletesImmediately() throws Exception {
        var hub = new TestHub(Duration.ofHours(6));
        var id = UUID.randomUUID();
        var live = (RecordingEmitter) hub.subscribe(id);

        hub.complete(id, "SUCCESSFUL");
        var late = (RecordingEmitter) hub.subscribe(id);

        assertThat(live.completed).isTrue();
        assertThat(late.completed).isTrue();
        assertThat(late.sent).hasSize(1);
        assertThat(late.sent.get(0)).contains("status").contains("SUCCESSFUL");
        assertThat(emitters(hub)).doesNotContainKey(id);
    }

    @Test
    void completedJobsAreForgottenAfterTenMinutes() throws Exception {
        var hub = new TestHub(Duration.ofHours(6));
        var id = UUID.randomUUID();
        hub.complete(id, "FAILED");

        hub.now = hub.now.plus(Duration.ofMinutes(11));
        var late = (RecordingEmitter) hub.subscribe(id);

        assertThat(late.completed).isFalse();
        assertThat(late.sent).isEmpty();
        assertThat(emitters(hub).get(id)).containsExactly(late);
    }

    @Test
    void removedSubscribersDoNotLeaveEmptyLists() throws Exception {
        var hub = new TestHub(Duration.ofHours(6));
        var id = UUID.randomUUID();
        var bad = new RecordingEmitter(0L);
        bad.completed = true; // send fails
        emitters(hub).computeIfAbsent(id, k -> new java.util.concurrent.CopyOnWriteArrayList<>()).add(bad);

        hub.publish(id, "line");

        assertThat(emitters(hub)).doesNotContainKey(id);
    }
}
