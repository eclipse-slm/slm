package org.eclipse.slm.ansible_service.service.app.launcher;

import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.async.ResultCallback;
import com.github.dockerjava.api.command.PullImageResultCallback;
import com.github.dockerjava.api.command.WaitContainerResultCallback;
import com.github.dockerjava.api.exception.NotFoundException;
import com.github.dockerjava.api.exception.NotModifiedException;
import com.github.dockerjava.api.model.Capability;
import com.github.dockerjava.api.model.Container;
import com.github.dockerjava.api.model.Frame;
import com.github.dockerjava.api.model.HostConfig;
import com.github.dockerjava.api.model.LogConfig;
import com.github.dockerjava.api.model.StreamType;
import org.eclipse.slm.ansible_service.service.app.launcher.FollowingLogStream.ContainerStatus;
import org.eclipse.slm.ansible_service.service.app.workspace.TarWriter;
import org.eclipse.slm.ansible_service.service.app.workspace.WorkspaceBundle;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * Runs jobs as containers on a Docker engine. The workspace is copied into the container as a tar archive before it
 * is started, so no filesystem has to be shared with the engine.
 *
 * <p>Job containers drop all capabilities, may not gain privileges, have no swap and a limited number of processes.
 *
 * <p><b>Logs must not be rotated:</b> a re-attach (and a re-opened log stream, see {@link FollowingLogStream})
 * replays the complete output from the beginning and skips what was already delivered. Job containers therefore use
 * the {@code json-file} log driver without rotation options ({@link #jobLogConfig()}). The Docker daemon merges its
 * own default {@code log-opts} (daemon.json) into a container's log config if the container uses the daemon's default
 * driver; such a daemon must not configure rotation ({@code max-size}/{@code max-file}) for {@code json-file}, since
 * an unlimited size cannot be requested per container. If rotation happens nevertheless, a truncated replay is
 * detected by event counter where possible and reported as incomplete output ({@link JobHandle.Result#logComplete()}).
 * Job output is kept until the container is removed by {@link JobHandle#await()}.
 *
 * <p>Implements the contracts of {@link JobContainerLauncher}, {@link JobHandle} and {@link JobListener}.
 */
public class DockerJobContainerLauncher implements JobContainerLauncher {

    private static final Logger LOG = LoggerFactory.getLogger(DockerJobContainerLauncher.class);

    public static final String LABEL_JOB_ID = "slm.job-id";
    static final String LABEL_DEADLINE = "slm.job-deadline";
    static final int STOP_GRACE_SECONDS = 10;
    static final long PIDS_LIMIT = 512L;
    /** Maximum length of a single output line; longer lines are truncated. */
    static final int MAX_LINE_BYTES = 8 * 1024 * 1024;
    /** How long {@link JobHandle#await()} waits for the log stream to drain after the container exited. */
    static final Duration LOG_DRAIN_COMPLETED = Duration.ofSeconds(60);
    /** How long {@link JobHandle#await()} waits for the log stream to drain after a timeout or cancel. */
    static final Duration LOG_DRAIN_ABORTED = Duration.ofSeconds(30);
    private static final Duration LOG_REOPEN_BACKOFF = Duration.ofMillis(250);
    private static final Duration WAIT_RETRY_DELAY = Duration.ofSeconds(1);
    private static final Duration MAX_WAIT_RETRY_DELAY = Duration.ofSeconds(10);

    private final DockerClient docker;
    private final RunnerEventParser parser;

    public DockerJobContainerLauncher(DockerClient docker, RunnerEventParser parser) {
        this.docker = docker;
        this.parser = parser;
    }

    /**
     * {@inheritDoc}
     *
     * <p>An image reference without tag and digest is pulled as {@code :latest} (the Docker API would otherwise pull
     * all tags of the repository).
     */
    @Override
    public void ensureImage(String image) {
        try {
            this.inspectImage(image);
        } catch (NotFoundException e) {
            this.pullImage(image);
        }
    }

    @Override
    public boolean isImagePresent(String image) {
        try {
            this.inspectImage(image);
            return true;
        } catch (NotFoundException e) {
            return false;
        }
    }

    /** {@inheritDoc} A missing tag defaults to {@code :latest} (see {@link #ensureImage}). */
    @Override
    public void pullImage(String image) {
        try {
            var pull = this.docker.pullImageCmd(image);
            if (!hasTagOrDigest(image)) {
                pull = pull.withTag("latest");
            }
            var pulled = pull.exec(new PullImageResultCallback()).awaitCompletion(15, TimeUnit.MINUTES);
            if (!pulled) {
                throw new IllegalStateException("Timed out pulling " + image);
            }
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while pulling " + image, ie);
        }
    }

    /** Attempts of the image inspection (see {@link #inspectImage}). */
    static final int INSPECT_ATTEMPTS = 5;

    /**
     * The Docker socket proxy closes idle keep-alive connections (HAProxy {@code timeout http-keep-alive 10s}) while
     * the client pool still holds them, so the first request on such a connection fails with an I/O error. Every
     * failed attempt discards the broken connection; retry (a missing image is not an error here).
     */
    private void inspectImage(String image) {
        for (int attempt = 1; ; attempt++) {
            try {
                this.docker.inspectImageCmd(image).exec();
                return;
            } catch (NotFoundException e) {
                throw e;
            } catch (RuntimeException e) {
                if (attempt >= INSPECT_ATTEMPTS) {
                    throw e;
                }
                LOG.debug("Inspecting image failed (attempt {}, {}), retrying", attempt, e.getClass().getSimpleName());
            }
        }
    }

    /** @return {@code json-file} without rotation options, so the complete output can be replayed (see class doc) */
    static LogConfig jobLogConfig() {
        return new LogConfig(LogConfig.LoggingType.JSON_FILE, Map.of());
    }

    /**
     * @return whether the image reference names a tag or digest; a {@code :} before the last {@code /} belongs to a
     * registry port (e.g. {@code host:5000/img})
     */
    static boolean hasTagOrDigest(String image) {
        if (image.indexOf('@') >= 0) {
            return true;
        }
        return image.indexOf(':', image.lastIndexOf('/') + 1) >= 0;
    }

    @Override
    public JobHandle start(UUID jobId, WorkspaceBundle bundle, ContainerSpec spec, JobListener listener) {
        var deadline = Instant.now().plus(spec.timeout());
        var memoryBytes = spec.memoryMb() * 1024 * 1024;
        var hostConfig = HostConfig.newHostConfig()
                .withNetworkMode(spec.network())
                .withSecurityOpts(List.of("no-new-privileges"))
                .withCapDrop(Capability.ALL)
                .withPidsLimit(PIDS_LIMIT)
                .withTmpFs(Map.of("/tmp", "rw,size=256m"))
                .withMemory(memoryBytes)
                .withMemorySwap(memoryBytes) // same as memory: no swap
                .withNanoCPUs((long) (spec.cpus() * 1_000_000_000L))
                .withLogConfig(jobLogConfig());
        var env = spec.env().entrySet().stream().map(e -> e.getKey() + "=" + e.getValue()).toList();

        var containerId = this.docker.createContainerCmd(spec.image())
                .withName("slm-job-" + jobId)
                .withLabels(Map.of(LABEL_JOB_ID, jobId.toString(), LABEL_DEADLINE, deadline.toString()))
                .withCmd(spec.command())
                .withEnv(env)
                .withUser(spec.uid() + ":" + spec.gid())
                .withWorkingDir("/runner")
                .withHostConfig(hostConfig)
                .exec()
                .getId();

        try {
            var tar = TarWriter.toTar(bundle, spec.uid(), spec.gid());
            this.docker.copyArchiveToContainerCmd(containerId)
                    .withTarInputStream(new ByteArrayInputStream(tar))
                    .withRemotePath("/")
                    .exec();
            this.docker.startContainerCmd(containerId).exec();
            return attach(containerId, deadline, 0, listener);
        } catch (RuntimeException | Error e) {
            remove(containerId);
            throw e;
        }
    }

    /**
     * {@inheritDoc}
     *
     * <p>Docker API failures (e.g. the engine is unreachable) are propagated. {@link Optional#empty()} is returned if
     * no container carries the job's label, or if the container was created but never started (it is removed). If
     * several containers carry the label, the newest one is used.
     */
    @Override
    public Optional<JobHandle> reattach(UUID jobId, int lastCounter, JobListener listener) {
        var containers = this.docker.listContainersCmd()
                .withShowAll(true)
                .withLabelFilter(Map.of(LABEL_JOB_ID, jobId.toString()))
                .exec();
        if (containers.isEmpty()) {
            return Optional.empty();
        }
        if (containers.size() > 1) {
            LOG.warn("{} containers carry the label of job {}; re-attaching to the newest", containers.size(), jobId);
        }
        var container = containers.stream()
                .max(Comparator.comparingLong(c -> c.getCreated() == null ? Long.MIN_VALUE : c.getCreated()))
                .orElseThrow();
        if ("created".equalsIgnoreCase(container.getState())) {
            LOG.info("Container {} of job {} was never started; removing it", container.getId(), jobId);
            try {
                this.docker.removeContainerCmd(container.getId()).withForce(true).exec();
            } catch (NotFoundException e) {
                LOG.debug("Container {} is already gone", container.getId());
            }
            return Optional.empty();
        }
        return Optional.of(attach(container.getId(), deadlineOf(jobId, container), lastCounter, listener));
    }

    private static Instant deadlineOf(UUID jobId, Container container) {
        var deadlineLabel = container.getLabels() == null ? null : container.getLabels().get(LABEL_DEADLINE);
        if (deadlineLabel == null) {
            throw new IllegalStateException("Container " + container.getId() + " of job " + jobId
                    + " has no " + LABEL_DEADLINE + " label");
        }
        return Instant.parse(deadlineLabel);
    }

    private JobHandle attach(String containerId, Instant deadline, int lastCounter, JobListener listener) {
        var logs = new FollowingLogStream(containerId,
                callback -> this.docker.logContainerCmd(containerId)
                        .withStdOut(true).withStdErr(true).withFollowStream(true)
                        .exec(callback),
                () -> containerStatus(containerId),
                deadline, this.parser, lastCounter, listener, MAX_LINE_BYTES, LOG_REOPEN_BACKOFF);
        logs.start();
        return new DockerJobHandle(containerId, deadline, logs);
    }

    private ContainerStatus containerStatus(String containerId) {
        try {
            var state = this.docker.inspectContainerCmd(containerId).exec().getState();
            if (state == null || state.getRunning() == null) {
                return ContainerStatus.UNKNOWN;
            }
            return state.getRunning() ? ContainerStatus.RUNNING : ContainerStatus.EXITED;
        } catch (NotFoundException e) {
            return ContainerStatus.GONE;
        }
    }

    /** The container was removed (e.g. externally) before its exit code could be read. */
    private static final class ContainerGoneException extends Exception {
        ContainerGoneException(Throwable cause) {
            super(cause);
        }
    }

    private final class DockerJobHandle implements JobHandle {

        private enum State { RUNNING, CANCEL_REQUESTED, FINISHED }

        private final String containerId;
        private final Instant deadline;
        private final FollowingLogStream logs;
        private final AtomicReference<State> state = new AtomicReference<>(State.RUNNING);
        private final AtomicBoolean awaited = new AtomicBoolean();
        private int dockerFailures;

        DockerJobHandle(String containerId, Instant deadline, FollowingLogStream logs) {
            this.containerId = containerId;
            this.deadline = deadline;
            this.logs = logs;
        }

        @Override
        public String containerId() {
            return this.containerId;
        }

        @Override
        public void cancel() {
            // Only a cancel of a running job stops the container; calls while a stop request is in flight, after it
            // succeeded and after the job finished (or await() returned) are no-ops. If the stop request fails, the
            // job is running again from cancel()'s point of view, so a later call retries.
            if (this.state.compareAndSet(State.RUNNING, State.CANCEL_REQUESTED) && !stop(this.containerId)) {
                this.state.compareAndSet(State.CANCEL_REQUESTED, State.RUNNING);
            }
        }

        @Override
        public Result await() {
            if (!this.awaited.compareAndSet(false, true)) {
                throw new IllegalStateException("await() must be called at most once");
            }
            var interrupted = false;
            var gone = false;
            Outcome outcome;
            int exitCode = -1;
            try {
                Integer exited = null;
                try {
                    exited = waitForExit();
                } catch (InterruptedException e) {
                    interrupted = true;
                } catch (ContainerGoneException e) {
                    gone = true;
                }

                if (interrupted) {
                    this.state.set(State.FINISHED);
                    stop(this.containerId);
                    outcome = Outcome.CANCELED;
                } else if (gone) {
                    var canceled = !this.state.compareAndSet(State.RUNNING, State.FINISHED);
                    LOG.warn("Container {} disappeared before its exit code could be read", this.containerId);
                    outcome = canceled ? Outcome.CANCELED : Outcome.COMPLETED;
                } else if (exited == null) {
                    var timedOut = this.state.compareAndSet(State.RUNNING, State.FINISHED);
                    stop(this.containerId);
                    outcome = timedOut ? Outcome.TIMED_OUT : Outcome.CANCELED;
                } else {
                    var completed = this.state.compareAndSet(State.RUNNING, State.FINISHED);
                    outcome = completed ? Outcome.COMPLETED : Outcome.CANCELED;
                    exitCode = completed ? exited : -1;
                }

                if (!interrupted && !drainLogs(outcome == Outcome.COMPLETED ? LOG_DRAIN_COMPLETED : LOG_DRAIN_ABORTED)) {
                    interrupted = true;
                    stop(this.containerId);
                    outcome = Outcome.CANCELED;
                    exitCode = -1;
                }
            } finally {
                // After close() no listener callback is running or will run any more.
                this.logs.close();
                this.state.set(State.FINISHED);
                remove(this.containerId);
                if (interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
            return new Result(outcome, exitCode, !gone && this.logs.isComplete());
        }

        /**
         * Waits until the container exited or the deadline passed. Docker failures are retried with backoff (the
         * first one is logged at WARN, further ones at DEBUG).
         *
         * @return the exit code, or {@code null} if the deadline passed while the container was still running, or if
         * its state could not be inspected once the deadline had passed (reported as {@link Outcome#TIMED_OUT})
         * @throws ContainerGoneException if the container no longer exists
         */
        private Integer waitForExit() throws InterruptedException, ContainerGoneException {
            var retryDelay = WAIT_RETRY_DELAY;
            while (true) {
                var remaining = Duration.between(Instant.now(), this.deadline);
                if (remaining.isNegative() || remaining.isZero()) {
                    // e.g. re-attached after the deadline: report the exit code if the container already exited
                    try {
                        return exitCodeIfExited();
                    } catch (NotFoundException e) {
                        throw new ContainerGoneException(e);
                    } catch (RuntimeException e) {
                        dockerFailure("Inspect", e);
                        return null;
                    }
                }
                WaitContainerResultCallback callback = null;
                try {
                    callback = docker.waitContainerCmd(this.containerId).exec(new WaitContainerResultCallback());
                    if (callback.awaitCompletion(remaining.toMillis(), TimeUnit.MILLISECONDS)) {
                        return callback.awaitStatusCode();
                    }
                } catch (RuntimeException e) {
                    // The wait request failed (e.g. connection reset); fall back to inspecting the container.
                    dockerFailure("Waiting for", e);
                    Integer exitCode;
                    try {
                        exitCode = exitCodeIfExited();
                    } catch (NotFoundException notFound) {
                        throw new ContainerGoneException(notFound);
                    } catch (RuntimeException inspectFailure) {
                        dockerFailure("Inspect", inspectFailure);
                        exitCode = null;
                    }
                    if (exitCode != null) {
                        return exitCode;
                    }
                    Thread.sleep(Math.max(1, Math.min(retryDelay.toMillis(), remaining.toMillis())));
                    retryDelay = retryDelay.multipliedBy(2).compareTo(MAX_WAIT_RETRY_DELAY) > 0
                            ? MAX_WAIT_RETRY_DELAY : retryDelay.multipliedBy(2);
                } finally {
                    if (callback != null) {
                        closeQuietly(callback);
                    }
                }
            }
        }

        private void dockerFailure(String what, RuntimeException e) {
            if (++this.dockerFailures == 1) {
                LOG.warn("{} container {} failed: {}", what, this.containerId, e.toString());
            } else {
                LOG.debug("{} container {} failed (failure {}): {}", what, this.containerId, this.dockerFailures,
                        e.toString());
            }
        }

        private Integer exitCodeIfExited() {
            var containerState = docker.inspectContainerCmd(this.containerId).exec().getState();
            if (containerState == null || Boolean.TRUE.equals(containerState.getRunning())
                    || containerState.getExitCodeLong() == null) {
                return null;
            }
            return containerState.getExitCodeLong().intValue();
        }

        /** @return {@code false} if the calling thread was interrupted while waiting */
        private boolean drainLogs(Duration timeout) {
            try {
                if (!this.logs.awaitEnd(timeout)) {
                    LOG.warn("Log stream of container {} did not complete within {}", this.containerId, timeout);
                }
            } catch (InterruptedException e) {
                return false;
            }
            return true;
        }
    }

    /** @return {@code true} if the container is stopped (or was already stopped or is gone) */
    private boolean stop(String containerId) {
        try {
            this.docker.stopContainerCmd(containerId).withTimeout(STOP_GRACE_SECONDS).exec();
            return true;
        } catch (NotModifiedException | NotFoundException e) {
            return true;
        } catch (Exception e) {
            LOG.warn("Stop of container {} failed: {}", containerId, e.toString());
            return false;
        }
    }

    private void remove(String containerId) {
        try {
            this.docker.removeContainerCmd(containerId).withForce(true).exec();
        } catch (NotFoundException e) {
            LOG.debug("Container {} is already removed", containerId);
        } catch (Exception e) {
            LOG.warn("Remove of container {} failed: {}", containerId, e.getMessage());
        }
    }

    private static void closeQuietly(Closeable closeable) {
        try {
            closeable.close();
        } catch (IOException | RuntimeException e) {
            LOG.debug("Close failed: {}", e.toString());
        }
    }

    /**
     * Re-assembles docker log frames into lines (one buffer per stream, so interleaved stdout/stderr frames do not
     * mix), decodes them as UTF-8 and hands them to the consumer.
     *
     * <ul>
     *     <li>Sequential: docker-java delivers the frames of one stream sequentially; additionally all processing
     *     happens under {@link #lock}, so the consumer is never invoked concurrently and sees lines in output
     *     order (complete lines in the order they were completed; the trailing partial lines flushed at the end in
     *     the order they started).</li>
     *     <li>Lines longer than {@code maxLineBytes} are truncated (the rest is discarded, logged once per line).</li>
     *     <li>Exceptions and errors of the consumer (except {@link VirtualMachineError}) are logged and swallowed.</li>
     *     <li>After {@link #close()} returned, the consumer is not invoked any more.</li>
     * </ul>
     */
    static class LineCallback extends ResultCallback.Adapter<Frame> {

        private final Consumer<String> lineConsumer;
        private final int maxLineBytes;
        private final Object lock = new Object();
        private final Map<StreamType, LineBuffer> buffers = new EnumMap<>(StreamType.class);
        private final AtomicBoolean closed = new AtomicBoolean();
        /** Orders the partial lines of the streams by when they started (guarded by lock). */
        private long sequence;

        LineCallback(Consumer<String> lineConsumer, int maxLineBytes) {
            this.lineConsumer = lineConsumer;
            this.maxLineBytes = maxLineBytes;
        }

        @Override
        public void onNext(Frame frame) {
            synchronized (this.lock) {
                if (this.closed.get() || frame.getPayload() == null) {
                    return;
                }
                var buffer = this.buffers.computeIfAbsent(frame.getStreamType(), t -> new LineBuffer());
                var payload = frame.getPayload();
                int start = 0;
                for (int i = 0; i < payload.length; i++) {
                    if (payload[i] == '\n') {
                        buffer.append(payload, start, i - start, this.maxLineBytes, ++this.sequence);
                        emit(buffer);
                        start = i + 1;
                    }
                }
                buffer.append(payload, start, payload.length - start, this.maxLineBytes, ++this.sequence);
            }
        }

        @Override
        public void onStart(Closeable stream) {
            super.onStart(stream);
            if (this.closed.get()) {
                // closed before the response arrived: do not keep the connection open
                closeQuietly(stream);
            }
        }

        @Override
        public void onComplete() {
            flushPartialLines();
            super.onComplete();
        }

        /**
         * Emits the incomplete trailing line of each stream, if any (unless closed), in output order: the line that
         * started first is emitted first.
         */
        void flushPartialLines() {
            synchronized (this.lock) {
                if (!this.closed.get()) {
                    var partial = this.buffers.values().stream()
                            .filter(buffer -> buffer.size() > 0 || buffer.truncated)
                            .sorted(Comparator.comparingLong(buffer -> buffer.startedAt))
                            .toList();
                    partial.forEach(this::emit);
                }
            }
        }

        @Override
        public void close() {
            synchronized (this.lock) {
                this.closed.set(true);
                this.buffers.clear();
            }
            try {
                super.close();
            } catch (IOException e) {
                LOG.debug("Closing log stream failed: {}", e.toString());
            }
        }

        private void emit(LineBuffer buffer) {
            var line = buffer.takeLine();
            if (this.closed.get()) {
                return;
            }
            try {
                this.lineConsumer.accept(line);
            } catch (Throwable e) {
                FollowingLogStream.rethrowIfFatal(e);
                LOG.warn("Processing of an output line failed with {}; continuing", e.getClass().getName());
                LOG.debug("Processing of an output line failed", e);
            }
        }

        private static final class LineBuffer extends ByteArrayOutputStream {
            private boolean truncated;
            /** Sequence number of the frame the current line started in. */
            private long startedAt;

            void append(byte[] bytes, int offset, int length, int maxLineBytes, long sequence) {
                if (this.count == 0 && !this.truncated && length > 0) {
                    this.startedAt = sequence;
                }
                var room = maxLineBytes - this.count;
                if (length > room) {
                    if (!this.truncated) {
                        this.truncated = true;
                        LOG.warn("Output line exceeds {} bytes; discarding the rest of the line", maxLineBytes);
                    }
                    length = Math.max(room, 0);
                }
                write(bytes, offset, length);
            }

            String takeLine() {
                var end = this.count;
                if (end > 0 && this.buf[end - 1] == '\r') {
                    end--;
                }
                var line = new String(this.buf, 0, end, StandardCharsets.UTF_8);
                reset();
                this.truncated = false;
                return line;
            }
        }
    }
}
