package org.eclipse.slm.ansible_service.service.app.launcher;

import com.github.dockerjava.api.async.ResultCallback;
import com.github.dockerjava.api.model.Frame;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.TreeSet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Follows the output of a job container and hands it to a {@link JobListener}, surviving broken log streams.
 *
 * <p>If a log stream fails, or ends while the container is still running (or its state is unknown), the stream is
 * re-opened from the beginning after a short backoff and the already delivered output is skipped:
 * <ul>
 *     <li>runner events by their counter (each counter is delivered at most once; counters {@code <= lastCounter}
 *     are never delivered),</li>
 *     <li>other (raw) lines by position: the replay is deterministic, so the first {@code n} raw lines of a re-opened
 *     stream are the {@code n} raw lines delivered before. Raw lines are only delivered if {@code lastCounter == 0}
 *     (a re-attach after a restart cannot tell which raw lines the previous service instance delivered).</li>
 * </ul>
 * An incomplete trailing line of a broken stream is discarded (it is replayed in full by the next stream); only the
 * stream that ends after the container stopped flushes its trailing lines (in output order).
 *
 * <p><b>Log rotation.</b> Position-skipping requires that every re-opened stream replays the output from its very
 * beginning, i.e. that the container's logs are never rotated (the launcher configures the job container's log
 * driver accordingly, but a daemon-wide {@code log-opts} default such as {@code max-size} is merged into it by the
 * Docker daemon). As a safety net, the first event counter of each stream is compared with the first event counter
 * seen by the first stream that contained events: if a later replay starts with a greater counter, older output was
 * rotated away. From then on raw lines are no longer delivered (they cannot be matched by position any more), only
 * events with unseen counters are, and the stream is marked incomplete. Truncation that removes only raw lines (no
 * events) or happens before the first event was seen cannot be detected.
 *
 * <p><b>Event de-duplication</b> is bounded in memory independent of the counter values (see
 * {@link DeliveredCounters}).
 *
 * <p>Retries continue while the container runs (or its state cannot be determined) until the job's deadline, and
 * at most {@link #MAX_RETRIES_AFTER_EXIT} times after the container exited or the deadline passed. If the container
 * is gone (removed) or the retries are exhausted, the stream ends as incomplete ({@link #isComplete()} is
 * {@code false}).
 *
 * <p>Listener calls are sequential and never happen after {@link #close()} returned. Exceptions and errors thrown by
 * the parser or listener (except {@link VirtualMachineError}) are logged and swallowed.
 */
final class FollowingLogStream implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(FollowingLogStream.class);

    /** Retries after the container exited or the deadline passed, before the output is declared incomplete. */
    static final int MAX_RETRIES_AFTER_EXIT = 3;
    private static final Duration MAX_BACKOFF = Duration.ofSeconds(5);

    /** Opens a {@code logs --follow} stream of the container's complete output (from the beginning). */
    @FunctionalInterface
    interface Opener {
        void open(ResultCallback<Frame> callback);
    }

    enum ContainerStatus { RUNNING, EXITED, GONE, UNKNOWN }

    /** Determines the container's state; failures to determine it are reported as {@link ContainerStatus#UNKNOWN}. */
    @FunctionalInterface
    interface StatusProbe {
        ContainerStatus status();
    }

    private final String containerId;
    private final Opener opener;
    private final StatusProbe probe;
    private final Instant deadline;
    private final RunnerEventParser parser;
    private final int lastCounter;
    private final JobListener listener;
    private final int maxLineBytes;
    private final Duration initialBackoff;

    private final Object lock = new Object();
    private final CountDownLatch closedLatch = new CountDownLatch(1);
    private final CountDownLatch ended = new CountDownLatch(1);
    private Attempt current; // guarded by lock
    private boolean closed; // guarded by lock
    private volatile boolean complete;

    // Dispatch state, guarded by dispatchLock
    private final Object dispatchLock = new Object();
    private final DeliveredCounters deliveredCounters;
    private long rawLinesDelivered;
    private long rawLinesInAttempt;
    private boolean progress;
    /** First event counter of the first stream that contained events; {@code null} until such a stream was seen. */
    private Integer baselineFirstCounter;
    /** Whether the current stream has seen an event yet. */
    private boolean eventSeenInAttempt;
    /** Whether a replay was detected that no longer starts at the beginning of the output (see class doc). */
    private boolean truncated;

    FollowingLogStream(String containerId, Opener opener, StatusProbe probe, Instant deadline, RunnerEventParser parser,
                       int lastCounter, JobListener listener, int maxLineBytes, Duration initialBackoff) {
        this.containerId = containerId;
        this.opener = opener;
        this.probe = probe;
        this.deadline = deadline;
        this.parser = parser;
        this.lastCounter = lastCounter;
        this.listener = listener;
        this.maxLineBytes = maxLineBytes;
        this.initialBackoff = initialBackoff;
        this.deliveredCounters = new DeliveredCounters(lastCounter, DeliveredCounters.MAX_PENDING);
    }

    void start() {
        Thread.ofVirtual().name("slm-job-logs-" + this.containerId).start(this::run);
    }

    /**
     * Waits until the output was followed to its end or following it was given up (or {@link #close()} was called).
     *
     * @return {@code false} if the timeout elapsed first
     */
    boolean awaitEnd(Duration timeout) throws InterruptedException {
        return this.ended.await(timeout.toMillis(), TimeUnit.MILLISECONDS);
    }

    /** @return {@code true} if the complete output of the container was delivered */
    boolean isComplete() {
        return this.complete && !isTruncated();
    }

    private boolean isTruncated() {
        synchronized (this.dispatchLock) {
            return this.truncated;
        }
    }

    /** Stops following; after this method returned no listener callback is running or will run any more. */
    @Override
    public void close() {
        Attempt attempt;
        synchronized (this.lock) {
            this.closed = true;
            attempt = this.current;
        }
        this.closedLatch.countDown();
        if (attempt != null) {
            attempt.close();
        }
    }

    private boolean isClosed() {
        synchronized (this.lock) {
            return this.closed;
        }
    }

    private void run() {
        var backoff = this.initialBackoff;
        var retriesAfterExit = 0;
        var reconnects = 0;
        try {
            while (true) {
                var attempt = new Attempt();
                synchronized (this.dispatchLock) {
                    this.rawLinesInAttempt = 0;
                    this.progress = false;
                    this.eventSeenInAttempt = false;
                }
                synchronized (this.lock) {
                    if (this.closed) {
                        return;
                    }
                    this.current = attempt;
                }
                Throwable failure;
                try {
                    this.opener.open(attempt);
                    failure = attempt.awaitEnd();
                } catch (InterruptedException e) {
                    return;
                } catch (RuntimeException e) {
                    failure = e;
                }
                if (isClosed()) {
                    return;
                }

                var status = probeStatus();
                if (failure == null && (status == ContainerStatus.EXITED || status == ContainerStatus.GONE)) {
                    attempt.flushPartialLines();
                    this.complete = !isClosed();
                    return;
                }
                attempt.close(); // discards an incomplete trailing line; it is replayed by the next stream
                if (status == ContainerStatus.GONE) {
                    LOG.warn("Log stream of container {} failed and the container is gone; its output is incomplete",
                            this.containerId);
                    return;
                }
                var running = status == ContainerStatus.RUNNING || status == ContainerStatus.UNKNOWN;
                if (!running || !Instant.now().isBefore(this.deadline)) {
                    if (++retriesAfterExit > MAX_RETRIES_AFTER_EXIT) {
                        LOG.warn("Giving up following the logs of container {} after {} attempts; its output is "
                                + "incomplete", this.containerId, reconnects + 1);
                        return;
                    }
                }
                boolean progressed;
                synchronized (this.dispatchLock) {
                    progressed = this.progress;
                }
                if (progressed) {
                    backoff = this.initialBackoff;
                }
                reconnects++;
                var reason = failure == null ? "ended while the container is " + status : failure.toString();
                if (reconnects == 1) {
                    LOG.warn("Log stream of container {} {}; re-opening it", this.containerId,
                            failure == null ? reason : "failed with " + reason);
                } else {
                    LOG.debug("Log stream of container {} {}; re-opening it (reconnect {})", this.containerId,
                            failure == null ? reason : "failed with " + reason, reconnects);
                }
                if (this.closedLatch.await(backoff.toMillis(), TimeUnit.MILLISECONDS)) {
                    return;
                }
                backoff = backoff.multipliedBy(2).compareTo(MAX_BACKOFF) > 0 ? MAX_BACKOFF : backoff.multipliedBy(2);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Throwable t) {
            LOG.error("Following the logs of container {} failed", this.containerId, t);
            if (t instanceof VirtualMachineError vmError) {
                throw vmError;
            }
        } finally {
            synchronized (this.lock) {
                this.current = null;
            }
            this.ended.countDown();
        }
    }

    private ContainerStatus probeStatus() {
        try {
            var status = this.probe.status();
            return status == null ? ContainerStatus.UNKNOWN : status;
        } catch (RuntimeException e) {
            LOG.debug("Determining the state of container {} failed: {}", this.containerId, e.toString());
            return ContainerStatus.UNKNOWN;
        }
    }

    /** Parses a line, skips already delivered output and notifies the listener. */
    private void dispatch(String line) {
        synchronized (this.dispatchLock) {
            Optional<RunnerEvent> event;
            try {
                event = this.parser.parseLine(line);
            } catch (Throwable t) {
                rethrowIfFatal(t);
                warn("Parsing output", t);
                event = Optional.empty();
            }
            if (event.isPresent()) {
                var ev = event.get();
                checkReplayStart(ev.counter());
                if (this.deliveredCounters.add(ev.counter())) {
                    this.progress = true;
                    if (ev.stdout() != null && !ev.stdout().isEmpty()) {
                        notifyListener(() -> this.listener.onLogLine(ev.stdout()));
                    }
                    notifyListener(() -> this.listener.onEvent(ev));
                }
            } else if (this.lastCounter == 0 && !this.truncated && ++this.rawLinesInAttempt > this.rawLinesDelivered) {
                this.rawLinesDelivered++;
                this.progress = true;
                notifyListener(() -> this.listener.onLogLine(line));
            }
        }
    }

    /** Detects a replay that no longer starts at the beginning of the output (rotated logs); see class doc. */
    private void checkReplayStart(int counter) {
        if (this.eventSeenInAttempt) {
            return;
        }
        this.eventSeenInAttempt = true;
        if (this.baselineFirstCounter == null) {
            this.baselineFirstCounter = counter;
        } else if (counter > this.baselineFirstCounter && !this.truncated) {
            this.truncated = true;
            LOG.warn("Re-opened log stream of container {} starts at event {} instead of {}: its logs were rotated "
                    + "or truncated; raw output lines are no longer delivered and the output is incomplete",
                    this.containerId, counter, this.baselineFirstCounter);
        }
    }

    private void notifyListener(Runnable callback) {
        try {
            callback.run();
        } catch (Throwable t) {
            rethrowIfFatal(t);
            warn("Listener", t);
        }
    }

    static void rethrowIfFatal(Throwable t) {
        if (t instanceof VirtualMachineError vmError) {
            throw vmError;
        }
    }

    /** Logs a failure without the output line it occurred on (which may contain sensitive data). */
    private void warn(String what, Throwable e) {
        LOG.warn("{} of container {} failed with {}; continuing", what, this.containerId, e.getClass().getName());
        LOG.debug("{} of container {} failed", what, this.containerId, e);
    }

    /**
     * The set of delivered event counters, bounded in memory independent of the counter values: a contiguous
     * high-water mark (all counters {@code <= highWater} count as delivered, initially {@code lastCounter}) plus a
     * small sorted set of delivered counters above it (out of order or after a gap). If that set exceeds
     * {@code maxPending} entries, the gaps below its smallest entry are assumed to be permanent (counters that will
     * never be produced) and the high-water mark advances past them (logged once at WARN); an event that does arrive in
     * such a gap later is not delivered. Counters {@code <= 0} are never delivered.
     *
     * <p>Not thread-safe (guarded by the caller).
     */
    static final class DeliveredCounters {

        /** ansible-runner counters are contiguous, so the pending set normally holds at most a few entries. */
        static final int MAX_PENDING = 10_000;

        private final int maxPending;
        private final TreeSet<Integer> pending = new TreeSet<>();
        private long highWater;
        private boolean warnedAboutDroppedGap;

        DeliveredCounters(int lastCounter, int maxPending) {
            this.highWater = Math.max(lastCounter, 0);
            this.maxPending = maxPending;
        }

        /** @return {@code true} if the counter was not delivered yet (it is now recorded as delivered) */
        boolean add(int counter) {
            if (counter <= this.highWater) {
                return false;
            }
            if (!this.pending.add(counter)) {
                return false;
            }
            advance();
            if (this.pending.size() > this.maxPending) {
                if (!this.warnedAboutDroppedGap) {
                    this.warnedAboutDroppedGap = true;
                    LOG.warn("More than {} event counters were delivered after a gap in the counters; assuming the "
                            + "missing counters are never produced", this.maxPending);
                }
                this.highWater = this.pending.pollFirst();
                advance();
            }
            return true;
        }

        private void advance() {
            while (!this.pending.isEmpty() && this.pending.first() == this.highWater + 1) {
                this.highWater = this.pending.pollFirst();
            }
        }

        int pendingSize() {
            return this.pending.size();
        }
    }

    /** One opened log stream; signals its end (completion, failure or close) instead of completing a latch. */
    private final class Attempt extends DockerJobContainerLauncher.LineCallback {

        private final CountDownLatch end = new CountDownLatch(1);
        private volatile Throwable failure;

        Attempt() {
            super(FollowingLogStream.this::dispatch, FollowingLogStream.this.maxLineBytes);
        }

        /** @return the failure of the stream, or {@code null} if it ended normally (or was closed) */
        Throwable awaitEnd() throws InterruptedException {
            this.end.await();
            return this.failure;
        }

        @Override
        public void onComplete() {
            // Do not flush the trailing line here: whether it is complete is decided once the container's state is
            // known (see run()).
            this.end.countDown();
        }

        @Override
        public void onError(Throwable throwable) {
            this.failure = throwable == null ? new IllegalStateException("log stream failed") : throwable;
            this.end.countDown();
        }

        @Override
        public void close() {
            super.close();
            this.end.countDown();
        }
    }
}
