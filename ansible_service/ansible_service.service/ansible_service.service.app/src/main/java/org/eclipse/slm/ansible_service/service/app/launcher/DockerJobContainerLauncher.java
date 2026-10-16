package org.eclipse.slm.ansible_service.service.app.launcher;

import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.async.ResultCallback;
import com.github.dockerjava.api.command.PullImageResultCallback;
import com.github.dockerjava.api.command.WaitContainerResultCallback;
import com.github.dockerjava.api.exception.NotFoundException;
import com.github.dockerjava.api.model.Frame;
import com.github.dockerjava.api.model.HostConfig;
import com.github.dockerjava.api.model.StreamType;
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
 * <p>Implements the contracts of {@link JobContainerLauncher}, {@link JobHandle} and {@link JobListener}.
 */
public class DockerJobContainerLauncher implements JobContainerLauncher {

    private static final Logger LOG = LoggerFactory.getLogger(DockerJobContainerLauncher.class);

    public static final String LABEL_JOB_ID = "slm.job-id";
    static final String LABEL_DEADLINE = "slm.job-deadline";
    static final int STOP_GRACE_SECONDS = 10;
    /** Maximum length of a single output line; longer lines are truncated. */
    static final int MAX_LINE_BYTES = 8 * 1024 * 1024;
    /** How long {@link JobHandle#await()} waits for the log stream to drain after the container exited. */
    static final Duration LOG_DRAIN_COMPLETED = Duration.ofSeconds(60);
    /** How long {@link JobHandle#await()} waits for the log stream to drain after a timeout or cancel. */
    static final Duration LOG_DRAIN_ABORTED = Duration.ofSeconds(30);
    private static final Duration WAIT_RETRY_DELAY = Duration.ofSeconds(1);

    private final DockerClient docker;
    private final RunnerEventParser parser;

    public DockerJobContainerLauncher(DockerClient docker, RunnerEventParser parser) {
        this.docker = docker;
        this.parser = parser;
    }

    @Override
    public void ensureImage(String image) {
        try {
            this.docker.inspectImageCmd(image).exec();
        } catch (NotFoundException e) {
            try {
                var pulled = this.docker.pullImageCmd(image).exec(new PullImageResultCallback())
                        .awaitCompletion(15, TimeUnit.MINUTES);
                if (!pulled) {
                    throw new IllegalStateException("Timed out pulling " + image);
                }
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted while pulling " + image, ie);
            }
        }
    }

    @Override
    public JobHandle start(UUID jobId, WorkspaceBundle bundle, ContainerSpec spec, JobListener listener) {
        var deadline = Instant.now().plus(spec.timeout());
        var hostConfig = HostConfig.newHostConfig()
                .withNetworkMode(spec.network())
                .withSecurityOpts(List.of("no-new-privileges"))
                .withTmpFs(Map.of("/tmp", "rw,size=256m"))
                .withMemory(spec.memoryMb() * 1024 * 1024)
                .withNanoCPUs((long) (spec.cpus() * 1_000_000_000L));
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
     * <p>Docker API failures (e.g. the engine is unreachable) are propagated; {@link Optional#empty()} is returned
     * only if no container carries the job's label.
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
        var container = containers.get(0);
        var deadlineLabel = container.getLabels() == null ? null : container.getLabels().get(LABEL_DEADLINE);
        if (deadlineLabel == null) {
            throw new IllegalStateException("Container " + container.getId() + " of job " + jobId
                    + " has no " + LABEL_DEADLINE + " label");
        }
        return Optional.of(attach(container.getId(), Instant.parse(deadlineLabel), lastCounter, listener));
    }

    private JobHandle attach(String containerId, Instant deadline, int lastCounter, JobListener listener) {
        var logCallback = this.docker.logContainerCmd(containerId)
                .withStdOut(true).withStdErr(true).withFollowStream(true)
                .exec(new LineCallback(line -> dispatch(containerId, line, lastCounter, listener), MAX_LINE_BYTES));
        return new DockerJobHandle(containerId, deadline, logCallback);
    }

    /** Parses a line and notifies the listener; listener and parser failures are logged and swallowed. */
    private void dispatch(String containerId, String line, int lastCounter, JobListener listener) {
        Optional<RunnerEvent> event;
        try {
            event = this.parser.parseLine(line);
        } catch (RuntimeException e) {
            warn("Parsing output", containerId, e);
            event = Optional.empty();
        }
        if (event.isPresent()) {
            var ev = event.get();
            if (ev.counter() > lastCounter) {
                if (ev.stdout() != null && !ev.stdout().isEmpty()) {
                    notify(containerId, () -> listener.onLogLine(ev.stdout()));
                }
                notify(containerId, () -> listener.onEvent(ev));
            }
        } else if (lastCounter == 0) {
            notify(containerId, () -> listener.onLogLine(line));
        }
    }

    private static void notify(String containerId, Runnable callback) {
        try {
            callback.run();
        } catch (RuntimeException e) {
            warn("Listener", containerId, e);
        }
    }

    /** Logs a failure without the output line it occurred on (which may contain sensitive data). */
    private static void warn(String what, String containerId, Throwable e) {
        LOG.warn("{} of container {} failed with {}; continuing", what, containerId, e.getClass().getName());
        LOG.debug("{} of container {} failed", what, containerId, e);
    }

    private final class DockerJobHandle implements JobHandle {

        private enum State { RUNNING, CANCEL_REQUESTED, FINISHED }

        private final String containerId;
        private final Instant deadline;
        private final LineCallback logCallback;
        private final AtomicReference<State> state = new AtomicReference<>(State.RUNNING);
        private final AtomicBoolean awaited = new AtomicBoolean();

        DockerJobHandle(String containerId, Instant deadline, LineCallback logCallback) {
            this.containerId = containerId;
            this.deadline = deadline;
            this.logCallback = logCallback;
        }

        @Override
        public String containerId() {
            return this.containerId;
        }

        @Override
        public void cancel() {
            // Only the first cancel of a running job stops the container; later calls and calls after the job
            // finished (or await() returned) are no-ops.
            if (this.state.compareAndSet(State.RUNNING, State.CANCEL_REQUESTED)) {
                stop(this.containerId);
            }
        }

        @Override
        public Result await() {
            if (!this.awaited.compareAndSet(false, true)) {
                throw new IllegalStateException("await() must be called at most once");
            }
            var interrupted = false;
            Result result;
            try {
                Integer exitCode = null;
                try {
                    exitCode = waitForExit();
                } catch (InterruptedException e) {
                    interrupted = true;
                }

                if (interrupted) {
                    this.state.set(State.FINISHED);
                    stop(this.containerId);
                    result = new Result(Outcome.CANCELED, -1);
                } else if (exitCode == null) {
                    var timedOut = this.state.compareAndSet(State.RUNNING, State.FINISHED);
                    stop(this.containerId);
                    result = new Result(timedOut ? Outcome.TIMED_OUT : Outcome.CANCELED, -1);
                } else {
                    var completed = this.state.compareAndSet(State.RUNNING, State.FINISHED);
                    result = completed ? new Result(Outcome.COMPLETED, exitCode) : new Result(Outcome.CANCELED, -1);
                }

                if (!interrupted && !drainLogs(result.outcome() == Outcome.COMPLETED
                        ? LOG_DRAIN_COMPLETED : LOG_DRAIN_ABORTED)) {
                    interrupted = true;
                    stop(this.containerId);
                    result = new Result(Outcome.CANCELED, -1);
                }
            } finally {
                // After close() no listener callback is running or will run any more.
                this.logCallback.close();
                this.state.set(State.FINISHED);
                remove(this.containerId);
                if (interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
            return result;
        }

        /**
         * Waits until the container exited or the deadline passed.
         *
         * @return the exit code, or {@code null} if the deadline passed while the container was still running
         */
        private Integer waitForExit() throws InterruptedException {
            while (true) {
                var remaining = Duration.between(Instant.now(), this.deadline);
                if (remaining.isNegative() || remaining.isZero()) {
                    // e.g. re-attached after the deadline: report the exit code if the container already exited
                    try {
                        return exitCodeIfExited();
                    } catch (RuntimeException e) {
                        LOG.debug("Inspect of container {} failed: {}", this.containerId, e.toString());
                        return null;
                    }
                }
                var callback = docker.waitContainerCmd(this.containerId).exec(new WaitContainerResultCallback());
                try {
                    if (callback.awaitCompletion(remaining.toMillis(), TimeUnit.MILLISECONDS)) {
                        return callback.awaitStatusCode();
                    }
                } catch (RuntimeException e) {
                    // The wait request failed (e.g. connection reset); fall back to inspecting the container.
                    LOG.warn("Waiting for container {} failed: {}", this.containerId, e.toString());
                    Integer exitCode;
                    try {
                        exitCode = exitCodeIfExited();
                    } catch (NotFoundException notFound) {
                        throw new IllegalStateException("Container " + this.containerId + " disappeared", notFound);
                    } catch (RuntimeException inspectFailure) {
                        LOG.debug("Inspect of container {} failed: {}", this.containerId, inspectFailure.toString());
                        exitCode = null;
                    }
                    if (exitCode != null) {
                        return exitCode;
                    }
                    Thread.sleep(WAIT_RETRY_DELAY.toMillis());
                } finally {
                    closeQuietly(callback);
                }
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
                if (!this.logCallback.awaitCompletion(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
                    LOG.warn("Log stream of container {} did not complete within {}", this.containerId, timeout);
                }
            } catch (InterruptedException e) {
                return false;
            } catch (RuntimeException e) {
                LOG.warn("Log stream of container {} failed: {}", this.containerId, e.toString());
            }
            return true;
        }
    }

    private void stop(String containerId) {
        try {
            this.docker.stopContainerCmd(containerId).withTimeout(STOP_GRACE_SECONDS).exec();
        } catch (Exception e) {
            LOG.debug("Stop of container {} failed: {}", containerId, e.getMessage());
        }
    }

    private void remove(String containerId) {
        try {
            this.docker.removeContainerCmd(containerId).withForce(true).exec();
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
     *     order.</li>
     *     <li>Lines longer than {@code maxLineBytes} are truncated (the rest is discarded, logged once per line).</li>
     *     <li>Exceptions of the consumer are logged and swallowed.</li>
     *     <li>After {@link #close()} returned, the consumer is not invoked any more.</li>
     * </ul>
     */
    static class LineCallback extends ResultCallback.Adapter<Frame> {

        private final Consumer<String> lineConsumer;
        private final int maxLineBytes;
        private final Object lock = new Object();
        private final Map<StreamType, LineBuffer> buffers = new EnumMap<>(StreamType.class);
        private final AtomicBoolean closed = new AtomicBoolean();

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
                        buffer.append(payload, start, i - start, this.maxLineBytes);
                        emit(buffer);
                        start = i + 1;
                    }
                }
                buffer.append(payload, start, payload.length - start, this.maxLineBytes);
            }
        }

        @Override
        public void onComplete() {
            synchronized (this.lock) {
                if (!this.closed.get()) {
                    for (var buffer : this.buffers.values()) {
                        if (buffer.size() > 0 || buffer.truncated) {
                            emit(buffer);
                        }
                    }
                }
            }
            super.onComplete();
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
            } catch (RuntimeException e) {
                LOG.warn("Processing of an output line failed with {}; continuing", e.getClass().getName());
                LOG.debug("Processing of an output line failed", e);
            }
        }

        private static final class LineBuffer extends ByteArrayOutputStream {
            private boolean truncated;

            void append(byte[] bytes, int offset, int length, int maxLineBytes) {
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
