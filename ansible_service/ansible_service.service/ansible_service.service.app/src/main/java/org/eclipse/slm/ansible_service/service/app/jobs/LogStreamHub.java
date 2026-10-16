package org.eclipse.slm.ansible_service.service.app.jobs;

import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/** Fans out live log lines of running jobs to SSE subscribers. */
@Component
public class LogStreamHub {

    private final Map<UUID, List<SseEmitter>> emitters = new ConcurrentHashMap<>();

    public SseEmitter subscribe(UUID jobId) {
        var emitter = new SseEmitter(0L);
        this.emitters.computeIfAbsent(jobId, id -> new CopyOnWriteArrayList<>()).add(emitter);
        emitter.onCompletion(() -> remove(jobId, emitter));
        emitter.onTimeout(() -> remove(jobId, emitter));
        emitter.onError(e -> remove(jobId, emitter));
        return emitter;
    }

    public void publish(UUID jobId, String line) {
        for (var emitter : this.emitters.getOrDefault(jobId, List.of())) {
            try {
                emitter.send(SseEmitter.event().name("log").data(line));
            } catch (Exception e) {
                // IOException (client gone) or IllegalStateException (already completed);
                // drop this subscriber only. Never log the line content.
                remove(jobId, emitter);
            }
        }
    }

    public void complete(UUID jobId, String status) {
        var removed = this.emitters.remove(jobId);
        if (removed == null) {
            return;
        }
        for (var emitter : removed) {
            try {
                emitter.send(SseEmitter.event().name("status").data(status));
                emitter.complete();
            } catch (Exception ignored) {
                // client already gone; must not affect other subscribers
            }
        }
    }

    private void remove(UUID jobId, SseEmitter emitter) {
        var list = this.emitters.get(jobId);
        if (list != null) {
            list.remove(emitter);
        }
    }
}
