package org.eclipse.slm.ansible_service.service.app.jobs;

import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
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
}
