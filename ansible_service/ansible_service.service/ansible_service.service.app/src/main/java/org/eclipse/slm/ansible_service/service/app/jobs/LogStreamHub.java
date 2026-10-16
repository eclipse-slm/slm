package org.eclipse.slm.ansible_service.service.app.jobs;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Fans out live log lines of running jobs to SSE subscribers.
 *
 * <p>Completed jobs are remembered for {@link #COMPLETED_RETENTION} together with their final status, so a client that
 * subscribes right after the job finished (e.g. it loaded the job just before) immediately receives the final
 * {@code status} event and the stream is closed instead of waiting until the emitter times out.
 */
@Component
public class LogStreamHub {

    static final Duration DEFAULT_TIMEOUT = Duration.ofHours(6);
    static final Duration COMPLETED_RETENTION = Duration.ofMinutes(10);

    private record Completed(String status, Instant at) {
    }

    private final Map<UUID, List<SseEmitter>> emitters = new ConcurrentHashMap<>();
    private final Map<UUID, Completed> completed = new ConcurrentHashMap<>();
    private final long timeoutMs;

    public LogStreamHub() {
        this(DEFAULT_TIMEOUT);
    }

    @Autowired
    public LogStreamHub(@Value("${ansible-service.jobs.log-stream-timeout:PT6H}") Duration timeout) {
        if (timeout == null || timeout.isNegative()) {
            throw new IllegalArgumentException("ansible-service.jobs.log-stream-timeout must be >= 0");
        }
        this.timeoutMs = timeout.toMillis();
    }

    public SseEmitter subscribe(UUID jobId) {
        var emitter = createEmitter(this.timeoutMs);
        this.emitters.computeIfAbsent(jobId, id -> new CopyOnWriteArrayList<>()).add(emitter);
        emitter.onCompletion(() -> remove(jobId, emitter));
        emitter.onTimeout(() -> remove(jobId, emitter));
        emitter.onError(e -> remove(jobId, emitter));
        // checked after registering: complete() records the status before it takes the emitters, so a subscriber
        // racing with complete() is either taken by complete() or sees the status here (possibly both: then the
        // second send fails on the completed emitter and is ignored)
        var done = recentlyCompleted(jobId);
        if (done != null) {
            remove(jobId, emitter);
            sendStatus(emitter, done.status());
        }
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
        purgeExpired();
        this.completed.put(jobId, new Completed(status, now()));
        var removed = this.emitters.remove(jobId);
        if (removed == null) {
            return;
        }
        for (var emitter : removed) {
            sendStatus(emitter, status);
        }
    }

    SseEmitter createEmitter(long timeoutMs) {
        return new SseEmitter(timeoutMs);
    }

    Instant now() {
        return Instant.now();
    }

    private static void sendStatus(SseEmitter emitter, String status) {
        try {
            emitter.send(SseEmitter.event().name("status").data(status));
            emitter.complete();
        } catch (Exception ignored) {
            // client already gone; must not affect other subscribers
        }
    }

    private Completed recentlyCompleted(UUID jobId) {
        var done = this.completed.get(jobId);
        if (done == null) {
            return null;
        }
        if (isExpired(done)) {
            this.completed.remove(jobId, done);
            return null;
        }
        return done;
    }

    private boolean isExpired(Completed done) {
        return done.at().plus(COMPLETED_RETENTION).isBefore(now());
    }

    private void purgeExpired() {
        this.completed.values().removeIf(this::isExpired);
    }

    private void remove(UUID jobId, SseEmitter emitter) {
        this.emitters.computeIfPresent(jobId, (id, list) -> {
            list.remove(emitter);
            return list.isEmpty() ? null : list;
        });
    }
}
