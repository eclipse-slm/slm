package org.eclipse.slm.ansible_service.service.app.jobs;

import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Fans out live log lines of running jobs to SSE subscribers.
 *
 * <p>{@link #publish} and {@link #complete} never write to a client on the caller's thread (the job listener or
 * runner): every subscriber has a bounded queue ({@link #DEFAULT_QUEUE_CAPACITY} lines) that is drained by its own
 * task on an executor (virtual threads), one task per subscriber at a time, so lines arrive in order. A subscriber
 * whose queue is full, whose send fails or whose send is in progress for longer than {@link #DEFAULT_SEND_TIMEOUT}
 * is dropped: it gets a {@code status} event {@value #DROPPED_STATUS} (best effort) and its stream is closed. Other
 * subscribers and the job are not affected.
 *
 * <p>{@link #complete} flushes the lines queued so far (best effort) and then sends the final {@code status} event.
 *
 * <p>Completed jobs are remembered for {@link #COMPLETED_RETENTION} together with their final status, so a client that
 * subscribes right after the job finished (e.g. it loaded the job just before) immediately receives the final
 * {@code status} event and the stream is closed instead of waiting until the emitter times out.
 */
@Component
public class LogStreamHub implements DisposableBean {

    static final Duration DEFAULT_TIMEOUT = Duration.ofHours(6);
    static final Duration COMPLETED_RETENTION = Duration.ofMinutes(10);
    static final int DEFAULT_QUEUE_CAPACITY = 1000;
    static final Duration DEFAULT_SEND_TIMEOUT = Duration.ofSeconds(30);
    static final String DROPPED_STATUS = "dropped";

    private record Completed(String status, Instant at) {
    }

    /** One SSE client of one job. */
    static final class Subscriber {
        final UUID jobId;
        final SseEmitter emitter;
        final BlockingQueue<String> queue;
        /** Whether a drain task is scheduled or running; at most one per subscriber. */
        final AtomicBoolean draining = new AtomicBoolean();
        /** Set once: completed, dropped or gone. Nothing is sent afterwards except by the one who closed it. */
        final AtomicBoolean closed = new AtomicBoolean();
        /** Final status to send after the queued lines, set by {@link #complete}. */
        volatile String finalStatus;
        volatile boolean sending;
        volatile long sendStartedNanos;

        Subscriber(UUID jobId, SseEmitter emitter, int capacity) {
            this.jobId = jobId;
            this.emitter = emitter;
            this.queue = new ArrayBlockingQueue<>(capacity);
        }
    }

    private final Map<UUID, List<Subscriber>> subscribers = new ConcurrentHashMap<>();
    private final Map<UUID, Completed> completed = new ConcurrentHashMap<>();
    private final long timeoutMs;
    private final Executor executor;
    private final ExecutorService ownedExecutor;
    private final int queueCapacity;
    private final long sendTimeoutNanos;

    public LogStreamHub() {
        this(DEFAULT_TIMEOUT);
    }

    @Autowired
    public LogStreamHub(@Value("${ansible-service.jobs.log-stream-timeout:PT6H}") Duration timeout) {
        this(timeout, null, DEFAULT_QUEUE_CAPACITY, DEFAULT_SEND_TIMEOUT);
    }

    /**
     * @param executor runs the per-subscriber drain tasks; {@code null}: an own virtual thread executor that is shut
     *                 down with the bean
     */
    LogStreamHub(Duration timeout, Executor executor, int queueCapacity, Duration sendTimeout) {
        if (timeout == null || timeout.isNegative()) {
            throw new IllegalArgumentException("ansible-service.jobs.log-stream-timeout must be >= 0");
        }
        if (queueCapacity <= 0 || sendTimeout == null || sendTimeout.isNegative() || sendTimeout.isZero()) {
            throw new IllegalArgumentException("queue capacity and send timeout must be > 0");
        }
        this.timeoutMs = timeout.toMillis();
        this.ownedExecutor = executor == null
                ? Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("sse-log-", 0).factory())
                : null;
        this.executor = executor == null ? this.ownedExecutor : executor;
        this.queueCapacity = queueCapacity;
        this.sendTimeoutNanos = sendTimeout.toNanos();
    }

    @Override
    public void destroy() {
        if (this.ownedExecutor != null) {
            this.ownedExecutor.shutdownNow();
        }
    }

    public SseEmitter subscribe(UUID jobId) {
        var emitter = createEmitter(this.timeoutMs);
        var subscriber = new Subscriber(jobId, emitter, this.queueCapacity);
        this.subscribers.computeIfAbsent(jobId, id -> new CopyOnWriteArrayList<>()).add(subscriber);
        emitter.onCompletion(() -> close(subscriber));
        emitter.onTimeout(() -> close(subscriber));
        emitter.onError(e -> close(subscriber));
        // checked after registering: complete() records the status before it takes the subscribers, so a subscriber
        // racing with complete() is either taken by complete() or sees the status here; 'closed' makes sure only one
        // of them sends the status
        var done = recentlyCompleted(jobId);
        if (done != null && subscriber.closed.compareAndSet(false, true)) {
            remove(subscriber);
            // the emitter has not been handed to Spring MVC yet: this send is buffered, no network I/O here
            sendStatus(emitter, done.status());
        }
        return emitter;
    }

    /** Queues the line for every subscriber of the job; never blocks and never writes to a client. */
    public void publish(UUID jobId, String line) {
        for (var subscriber : this.subscribers.getOrDefault(jobId, List.of())) {
            if (subscriber.closed.get()) {
                continue;
            }
            if (isStuck(subscriber) || !subscriber.queue.offer(line)) {
                drop(subscriber);
                continue;
            }
            schedule(subscriber);
        }
    }

    /**
     * Remembers the final status and closes the streams of all subscribers after their queued lines (best effort);
     * never writes to a client on the caller's thread.
     */
    public void complete(UUID jobId, String status) {
        purgeExpired();
        this.completed.put(jobId, new Completed(status, now()));
        var removed = this.subscribers.remove(jobId);
        if (removed == null) {
            return;
        }
        for (var subscriber : removed) {
            if (isStuck(subscriber)) {
                drop(subscriber);
                continue;
            }
            subscriber.finalStatus = status;
            schedule(subscriber);
        }
    }

    SseEmitter createEmitter(long timeoutMs) {
        return new SseEmitter(timeoutMs);
    }

    Instant now() {
        return Instant.now();
    }

    private void schedule(Subscriber subscriber) {
        if (!subscriber.draining.compareAndSet(false, true)) {
            return;
        }
        try {
            this.executor.execute(() -> drain(subscriber));
        } catch (RejectedExecutionException e) {
            subscriber.draining.set(false);
            drop(subscriber);
        }
    }

    /** Sends the queued lines and, once the queue is empty, the final status. Runs on the executor. */
    private void drain(Subscriber subscriber) {
        try {
            while (true) {
                String line;
                while (!subscriber.closed.get() && (line = subscriber.queue.poll()) != null) {
                    if (!send(subscriber, SseEmitter.event().name("log").data(line))) {
                        // client gone or emitter already completed. Never log the line content.
                        drop(subscriber);
                        return;
                    }
                }
                if (subscriber.closed.get()) {
                    return;
                }
                var status = subscriber.finalStatus;
                if (status != null && subscriber.queue.isEmpty()) {
                    if (subscriber.closed.compareAndSet(false, true)) {
                        sendStatus(subscriber.emitter, status);
                    }
                    return;
                }
                subscriber.draining.set(false);
                // a line or the final status may have arrived after the queue was found empty
                if ((subscriber.queue.isEmpty() && subscriber.finalStatus == null)
                        || !subscriber.draining.compareAndSet(false, true)) {
                    return;
                }
            }
        } catch (RuntimeException e) {
            drop(subscriber);
        }
    }

    private static boolean send(Subscriber subscriber, SseEmitter.SseEventBuilder event) {
        subscriber.sendStartedNanos = System.nanoTime();
        subscriber.sending = true;
        try {
            subscriber.emitter.send(event);
            return true;
        } catch (Exception e) {
            // IOException (client gone) or IllegalStateException (already completed)
            return false;
        } finally {
            subscriber.sending = false;
        }
    }

    /** A send to this subscriber has been in progress for longer than the send timeout. */
    private boolean isStuck(Subscriber subscriber) {
        return subscriber.sending && System.nanoTime() - subscriber.sendStartedNanos > this.sendTimeoutNanos;
    }

    /**
     * Removes the subscriber and closes its stream with a {@value #DROPPED_STATUS} status event (best effort, on the
     * executor: the emitter may be blocked in a send).
     */
    private void drop(Subscriber subscriber) {
        if (!subscriber.closed.compareAndSet(false, true)) {
            return;
        }
        remove(subscriber);
        subscriber.queue.clear();
        try {
            this.executor.execute(() -> sendStatus(subscriber.emitter, DROPPED_STATUS));
        } catch (RejectedExecutionException ignored) {
            // shutting down: the container closes the stream
        }
    }

    /** The client is gone (emitter completed, timed out or failed). */
    private void close(Subscriber subscriber) {
        subscriber.closed.set(true);
        remove(subscriber);
        subscriber.queue.clear();
    }

    private static void sendStatus(SseEmitter emitter, String status) {
        try {
            emitter.send(SseEmitter.event().name("status").data(status));
            emitter.complete();
        } catch (Exception e) {
            // client already gone; must not affect other subscribers
            try {
                emitter.complete();
            } catch (Exception ignored) {
                // already completed
            }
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

    private void remove(Subscriber subscriber) {
        this.subscribers.computeIfPresent(subscriber.jobId, (id, list) -> {
            list.remove(subscriber);
            return list.isEmpty() ? null : list;
        });
    }
}
