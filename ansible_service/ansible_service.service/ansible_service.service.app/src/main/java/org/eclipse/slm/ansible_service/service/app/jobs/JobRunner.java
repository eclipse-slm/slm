package org.eclipse.slm.ansible_service.service.app.jobs;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.eclipse.slm.ansible_service.api.model.*;
import org.eclipse.slm.ansible_service.service.app.config.AnsibleServiceProperties;
import org.eclipse.slm.ansible_service.service.app.context.JobPreparationException;
import org.eclipse.slm.ansible_service.service.app.context.SecretOutputs;
import org.eclipse.slm.ansible_service.service.app.launcher.*;
import org.eclipse.slm.ansible_service.service.app.persistence.*;
import org.eclipse.slm.ansible_service.service.app.workspace.PrivateDataDirBuilder;
import org.eclipse.slm.ansible_service.service.app.workspace.RepoFetcher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/**
 * Executes one job: PREPARING -> RUNNING -> final status.
 *
 * <p>Everything that ends up in the database, SSE streams or job events (log lines, event stdout/task/host, artifact
 * data, error messages) is masked with the job's secrets. Messages of unexpected exceptions are never logged or stored
 * because exceptions of Feign, Vault or Docker can contain tokens.
 *
 * <p>Every status change stores the job and its outbox entry in one transaction, so the published events always match
 * the stored status. Once the outcome of a started job is known it is never reclassified: if storing the final status
 * fails even after {@link #FINAL_SAVE_ATTEMPTS} attempts, the job keeps its previous status in the database and is
 * failed by {@link JobRecovery} after the next restart. SSE subscribers always get the final status.
 *
 * <p>Jobs can be canceled in every non-final state: a job that has not started its container yet is marked CANCELED
 * without being (further) prepared, a started one is stopped.
 *
 * <p>The runner resolves nothing itself: it takes the context that {@link JobService#create} resolved with the
 * caller's identity from {@link PreparedContexts}. A context is never held after the run, and the context of a job
 * canceled while it waits is dropped right away.
 */
public class JobRunner {

    private static final Logger LOG = LoggerFactory.getLogger(JobRunner.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    static final int MAX_ARTIFACT_BYTES = 1024 * 1024;
    static final int MAX_FAILURE_STDOUT = 1000;
    static final int FINAL_SAVE_ATTEMPTS = 3;
    static final String LOG_INCOMPLETE_MESSAGE = "Log stream incomplete; artifact data may be missing";
    /** Reserved {@code set_stats} key a playbook returns secrets under; never stored, streamed or returned. */
    public static final String SECRET_OUTPUTS_KEY = "slm_secret_outputs";
    static final String SECRET_OUTPUT_NOT_CONFIGURED_MESSAGE =
            "The playbook returned " + SECRET_OUTPUTS_KEY + " but the job has no secretOutputPath";
    static final String SECRET_OUTPUT_INVALID_MESSAGE =
            SECRET_OUTPUTS_KEY + " must be a map of names to string values";
    static final String PREPARED_CONTEXT_MISSING = "Prepared context missing";

    private final AnsibleJobRepository jobs;
    private final JobEventRepository events;
    private final JobLogChunkRepository logs;
    private final OutboxEntryRepository outbox;
    private final RepoFetcher repoFetcher;
    private final JobContainerLauncher launcher;
    private final LogStreamHub hub;
    private final AnsibleServiceProperties properties;
    private final PreparedContexts preparedContexts;
    private final PrivateDataDirBuilder dataDirBuilder;
    private final TransactionOperations transactions;
    private final Map<UUID, JobHandle> running = new ConcurrentHashMap<>();
    /** Jobs handed to this runner ({@link #register}) that have not finished yet. */
    private final Set<UUID> known = ConcurrentHashMap.newKeySet();
    private final Set<UUID> cancelRequested = ConcurrentHashMap.newKeySet();
    private volatile Duration retryBackoff = Duration.ofMillis(200);
    private volatile boolean closing;

    public JobRunner(AnsibleJobRepository jobs, JobEventRepository events, JobLogChunkRepository logs,
                     OutboxEntryRepository outbox, RepoFetcher repoFetcher, JobContainerLauncher launcher,
                     LogStreamHub hub, AnsibleServiceProperties properties, PreparedContexts preparedContexts,
                     PrivateDataDirBuilder dataDirBuilder, TransactionOperations transactions) {
        this.jobs = jobs;
        this.events = events;
        this.logs = logs;
        this.outbox = outbox;
        this.repoFetcher = repoFetcher;
        this.launcher = launcher;
        this.hub = hub;
        this.properties = properties;
        this.preparedContexts = preparedContexts;
        this.dataDirBuilder = dataDirBuilder;
        this.transactions = transactions;
    }

    /** Delay before the second attempt to store a final status; doubled for each further attempt. */
    void setRetryBackoff(Duration retryBackoff) {
        this.retryBackoff = retryBackoff;
    }

    /**
     * Announces a job that will be {@link #run} by this runner, so it can be canceled while it waits for an execution
     * slot. Must be followed by {@link #run} or {@link #unregister}.
     */
    public void register(UUID jobId) {
        this.known.add(jobId);
    }

    /** Forgets a {@link #register registered} job that will not be run (e.g. its execution was rejected). */
    public void unregister(UUID jobId) {
        this.known.remove(jobId);
        this.cancelRequested.remove(jobId);
    }

    /**
     * Jobs waiting in the executor queue are not started any more once the application shuts down: they stay PENDING
     * and are failed by {@link JobRecovery} after the restart. Running jobs are not interrupted; their containers
     * keep running and are re-attached after the restart.
     */
    @EventListener(ContextClosedEvent.class)
    public void onShutdown() {
        this.closing = true;
    }

    /**
     * Runs the job with the context prepared for it in {@link PreparedContexts}. Never throws (except
     * {@link VirtualMachineError}s); the final status is always sent to SSE subscribers.
     */
    public void run(UUID jobId, AnsibleJobCreateRequest request) {
        var state = new RunState();
        try {
            if (this.closing) {
                LOG.info("Job {} not started: service is shutting down", jobId);
                return;
            }
            state.job = this.jobs.findById(jobId).orElse(null);
            if (state.job == null) {
                LOG.warn("Job {} not found, not executed", jobId);
                return;
            }
            execute(state, request);
        } catch (Throwable t) {
            if (t instanceof VirtualMachineError vme) {
                throw vme;
            }
            // never log the exception itself: messages of Feign/Vault/Docker exceptions can contain tokens
            LOG.error("Job {} failed unexpectedly: {}", jobId, t.getClass().getSimpleName());
            if (state.job != null && state.finalStatus == null) {
                completeFinal(state, AnsibleJobStatus.FAILED, AnsibleJobErrorCode.INTERNAL_ERROR,
                        unexpected(t));
            }
        } finally {
            // never held after the run (shutdown, unknown job, failure before or after taking it)
            this.preparedContexts.discard(jobId);
            this.running.remove(jobId);
            this.known.remove(jobId);
            this.cancelRequested.remove(jobId);
            if (state.finalStatus != null) {
                this.hub.complete(jobId, state.finalStatus.name());
            }
        }
    }

    private void execute(RunState state, AnsibleJobCreateRequest request) {
        var job = state.job;
        var jobId = job.getId();
        // taken first: from now on the context only lives in this run
        var prepared = this.preparedContexts.take(jobId);
        if (this.cancelRequested.contains(jobId)) {
            // cancel() may also have dropped the context already
            completeFinal(state, AnsibleJobStatus.CANCELED, null, null);
            return;
        }
        if (prepared.isEmpty()) {
            // e.g. a job created by another instance or before a restart; the context is never persisted
            LOG.error("Job {} has no prepared context", jobId);
            completeFinal(state, AnsibleJobStatus.FAILED, AnsibleJobErrorCode.INTERNAL_ERROR, PREPARED_CONTEXT_MISSING);
            return;
        }
        var context = prepared.get();
        var outputWriter = this.preparedContexts.takeOutputWriter(jobId).orElse(null);
        var masker = SecretMasker.none();
        var listenerState = new ListenerState();
        JobHandle.Result result;
        try {
            transition(job, AnsibleJobStatus.PREPARING);
            var action = request.action();
            if (action.tokenAccess()) {
                throw new JobPreparationException(AnsibleJobErrorCode.TOKEN_ACCESS_NOT_SUPPORTED,
                        "tokenAccess is not supported yet");
            }
            checkImageAllowed(job.getImage());

            masker = new SecretMasker(context.allSecretValues());
            var jobMasker = masker;

            RepoFetcher.FetchedRepo repo;
            try {
                repo = invalidRequestOnIae(masker, () -> this.repoFetcher.fetch(action.repo(), action.ref(),
                        context.repoUsername(), context.repoPassword()));
            } catch (RepoFetcher.RepoFetchException e) {
                // RepoFetchException messages are free of credentials (URL redacted)
                throw new JobPreparationException(AnsibleJobErrorCode.REPO_CLONE_FAILED, masker.mask(e.getMessage()));
            }
            job.setCommitId(repo.commitId());
            var bundle = invalidRequestOnIae(masker, () -> this.dataDirBuilder.build(jobId, context, repo));
            var spec = invalidRequestOnIae(masker, () -> containerSpec(job, action));

            try {
                this.launcher.ensureImage(job.getImage());
            } catch (RuntimeException e) {
                // Docker messages may contain registry details, only a fixed reason or the exception type is reported
                throw new JobPreparationException(AnsibleJobErrorCode.IMAGE_PULL_FAILED,
                        "Image pull failed (" + imagePullReason(e) + ")");
            }

            if (this.cancelRequested.contains(jobId)) {
                completeFinal(state, AnsibleJobStatus.CANCELED, null, null);
                return;
            }
            var handle = this.launcher.start(jobId, bundle, spec, listener(jobId, jobMasker, listenerState));
            this.running.put(jobId, handle);
            try {
                if (this.cancelRequested.contains(jobId)) {
                    handle.cancel();
                }
                job.setContainerId(handle.containerId());
                job.setStartedAt(Instant.now());
                transition(job, AnsibleJobStatus.RUNNING);
            } catch (Throwable e) {
                // every started handle must be awaited, otherwise container and log follower are never released
                handle.cancel();
                handle.await();
                throw e;
            }
            result = handle.await();
        } catch (JobPreparationException e) {
            completeFinal(state, AnsibleJobStatus.FAILED, e.getErrorCode(), e.getMessage());
            return;
        } catch (Exception e) {
            // never log the exception itself: messages of Feign/Vault/Docker exceptions can contain tokens
            LOG.error("Job {} failed unexpectedly: {}", jobId, e.getClass().getSimpleName());
            completeFinal(state, AnsibleJobStatus.FAILED, AnsibleJobErrorCode.INTERNAL_ERROR, unexpected(e));
            return;
        }
        // outside of the try: the outcome is known now and must not be reclassified
        finish(state, result, masker, listenerState, outputWriter);
    }

    /**
     * Runs one of our own validating steps: an {@link IllegalArgumentException} it throws is a problem of the request
     * ({@link AnsibleJobErrorCode#INVALID_REQUEST}). Other {@link IllegalArgumentException}s are unexpected and become
     * {@link AnsibleJobErrorCode#INTERNAL_ERROR}.
     */
    private static String imagePullReason(RuntimeException e) {
        var reason = PullErrors.reason(e);
        return reason != null ? reason : e.getClass().getSimpleName();
    }

    private static <T> T invalidRequestOnIae(SecretMasker masker, Supplier<T> step) {
        try {
            return step.get();
        } catch (IllegalArgumentException e) {
            throw new JobPreparationException(AnsibleJobErrorCode.INVALID_REQUEST, masker.mask(e.getMessage()));
        }
    }

    private static String unexpected(Throwable t) {
        return "Unexpected error (" + t.getClass().getSimpleName() + ")";
    }

    /**
     * Monitors a job whose container survived a service restart until it ends and sets its final status. The job's
     * secrets are not known any more (they are never persisted), so output cannot be masked: logs, events and
     * artifact data after the restart are discarded (see {@link #resumeListener}). Never throws (except
     * {@link VirtualMachineError}s).
     */
    public void resume(AnsibleJobEntity job, JobHandle handle) {
        var state = new RunState();
        state.job = job;
        this.running.put(job.getId(), handle);
        try {
            JobHandle.Result result;
            try {
                result = handle.await();
            } catch (Exception e) {
                LOG.error("Monitoring resumed job {} failed unexpectedly: {}", job.getId(), e.getClass().getSimpleName());
                completeFinal(state, AnsibleJobStatus.FAILED, AnsibleJobErrorCode.INTERNAL_ERROR, unexpected(e));
                return;
            }
            finishResumed(state, result);
        } catch (Throwable t) {
            if (t instanceof VirtualMachineError vme) {
                throw vme;
            }
            LOG.error("Resumed job {} failed unexpectedly: {}", job.getId(), t.getClass().getSimpleName());
        } finally {
            this.running.remove(job.getId());
            this.cancelRequested.remove(job.getId());
            if (state.finalStatus != null) {
                this.hub.complete(job.getId(), state.finalStatus.name());
            }
        }
    }

    /** Listener for a re-attached job: discards all output, see {@link #resume}. */
    public JobListener resumeListener(AnsibleJobEntity job) {
        return new JobListener() {
            @Override
            public void onLogLine(String line) {
                // discarded: cannot be masked after a restart
            }

            @Override
            public void onEvent(RunnerEvent event) {
                // discarded: cannot be masked after a restart
            }
        };
    }

    /**
     * Requests cancellation of a job this runner knows (registered, running or resumed) and has not finished yet.
     *
     * @return {@code true} if the job is known and not finished: a started job is stopped, a job that has not started
     * its container yet is marked CANCELED by {@link #run} without being (further) prepared; {@code false} otherwise
     */
    public boolean cancel(UUID jobId) {
        var handle = this.running.get(jobId);
        if (handle != null) {
            handle.cancel();
            return true;
        }
        if (!this.known.contains(jobId)) {
            return false;
        }
        this.cancelRequested.add(jobId);
        // run() removes the job from 'known' before it clears the flag: if the job is not known any more, run() may
        // already have cleared the flag, so it is removed here to not leak it
        if (!this.known.contains(jobId)) {
            this.cancelRequested.remove(jobId);
            return false;
        }
        // after setting the flag: a run() that misses the context then sees the flag and reports CANCELED. A context
        // already taken by run() is not affected; run() checks the flag before starting the container.
        this.preparedContexts.discard(jobId);
        // the container may have been started between the first check and setting the flag
        handle = this.running.get(jobId);
        if (handle != null) {
            handle.cancel();
        }
        return true;
    }

    /** Called after {@link JobHandle#await()}: no listener callbacks happen any more. Never throws. */
    private void finish(RunState state, JobHandle.Result result, SecretMasker masker, ListenerState listenerState,
                        SecretOutputs.Writer outputWriter) {
        var job = state.job;
        try {
            var artifactData = listenerState.artifactData.get();
            if (artifactData != null) {
                job.setArtifactData(artifactData);
            }
            var recap = listenerState.recap.get();
            if (recap != null) {
                job.setRecap(recap);
            }
        } catch (RuntimeException e) {
            LOG.warn("Artifact data of job {} cannot be applied ({})", job.getId(), e.getClass().getSimpleName());
        }
        switch (result.outcome()) {
            case TIMED_OUT -> completeFinal(state, AnsibleJobStatus.TIMED_OUT, null, "Job exceeded its timeout");
            case CANCELED -> completeFinal(state, AnsibleJobStatus.CANCELED, null, null);
            case COMPLETED -> {
                if (result.exitCode() == 0) {
                    var outputFailure = storeSecretOutputs(job.getId(), listenerState, outputWriter);
                    if (outputFailure != null) {
                        completeFinal(state, AnsibleJobStatus.FAILED, outputFailure.getErrorCode(),
                                outputFailure.getMessage());
                        return;
                    }
                    String message = null;
                    if (!result.logComplete()) {
                        // not FAILED: the playbook succeeded, failing would make callers run it again
                        LOG.warn("Job {} succeeded but its log stream is incomplete; artifact data may be missing",
                                job.getId());
                        message = LOG_INCOMPLETE_MESSAGE;
                    }
                    completeFinal(state, AnsibleJobStatus.SUCCESSFUL, null, message);
                } else {
                    String message;
                    try {
                        message = masker.mask(failureSummary(listenerState, result.exitCode()));
                    } catch (RuntimeException e) {
                        message = "ansible-runner exited with code " + result.exitCode();
                    }
                    completeFinal(state, AnsibleJobStatus.FAILED, AnsibleJobErrorCode.PLAYBOOK_FAILED, message);
                }
            }
        }
    }

    /**
     * Writes the secrets the playbook returned under {@link #SECRET_OUTPUTS_KEY} to Vault. Only called for a
     * successful playbook run; for any other outcome the secrets are dropped.
     *
     * @return the failure that makes the job FAILED, or {@code null} if there was nothing to write or it succeeded.
     * The failure message never contains secret values.
     */
    private JobPreparationException storeSecretOutputs(UUID jobId, ListenerState listenerState,
                                                       SecretOutputs.Writer writer) {
        if (listenerState.secretOutputsInvalid.get()) {
            return new JobPreparationException(AnsibleJobErrorCode.PLAYBOOK_FAILED, SECRET_OUTPUT_INVALID_MESSAGE);
        }
        var values = listenerState.secretOutputs.get();
        if (values == null || values.isEmpty()) {
            return null;
        }
        if (writer == null) {
            return new JobPreparationException(AnsibleJobErrorCode.SECRET_OUTPUT_NOT_CONFIGURED,
                    SECRET_OUTPUT_NOT_CONFIGURED_MESSAGE);
        }
        try {
            writer.write(values);
            LOG.info("Job {}: {} secret output(s) written to Vault", jobId, values.size());
            return null;
        } catch (JobPreparationException e) {
            // sanitized: only status / exception class
            LOG.warn("Job {}: writing the secret outputs failed ({})", jobId, e.getErrorCode());
            return e;
        } catch (RuntimeException e) {
            LOG.warn("Job {}: writing the secret outputs failed ({})", jobId, e.getClass().getSimpleName());
            return new JobPreparationException(AnsibleJobErrorCode.DEPENDENCY_UNAVAILABLE,
                    "Writing the secret outputs to Vault failed");
        }
    }

    private void finishResumed(RunState state, JobHandle.Result result) {
        var job = state.job;
        switch (result.outcome()) {
            case TIMED_OUT -> completeFinal(state, AnsibleJobStatus.TIMED_OUT, null, "Job exceeded its timeout");
            case CANCELED -> completeFinal(state, AnsibleJobStatus.CANCELED, null, null);
            case COMPLETED -> {
                if (result.exitCode() == 0) {
                    LOG.warn("Job {} resumed after restart: logs, events and artifact data after the restart are not available",
                            job.getId());
                    completeFinal(state, AnsibleJobStatus.SUCCESSFUL, null, null);
                } else {
                    completeFinal(state, AnsibleJobStatus.FAILED, AnsibleJobErrorCode.PLAYBOOK_FAILED,
                            "Job finished after service restart with exit code " + result.exitCode()
                                    + "; logs are not available");
                }
            }
        }
    }

    /** Already masked: built from masked events only. */
    private static String failureSummary(ListenerState listenerState, int exitCode) {
        var failure = listenerState.firstFailure.get();
        if (failure != null) {
            return "Task '" + failure.task() + "' failed on host '" + failure.host() + "': "
                    + truncate(failure.stdout(), MAX_FAILURE_STDOUT);
        }
        return "ansible-runner exited with code " + exitCode;
    }

    /** State of one run, shared with the outer guard of {@link #run}. */
    private static final class RunState {
        AnsibleJobEntity job;
        /** Set as soon as the final status is decided, before it is stored. */
        volatile AnsibleJobStatus finalStatus;
    }

    /**
     * Results collected by the listener. Applied to the job only in {@link #finish}, i.e. after
     * {@link JobHandle#await()}, so the listener thread never modifies the entity while the runner thread stores it.
     */
    private static final class ListenerState {
        final AtomicReference<Map<String, Object>> artifactData = new AtomicReference<>();
        final AtomicReference<Map<String, Object>> recap = new AtomicReference<>();
        final AtomicReference<RunnerEvent> firstFailure = new AtomicReference<>();
        /** Secrets returned under {@link #SECRET_OUTPUTS_KEY}; never persisted, only handed to the Vault writer. */
        final AtomicReference<Map<String, String>> secretOutputs = new AtomicReference<>();
        final AtomicBoolean secretOutputsInvalid = new AtomicBoolean();
    }

    /**
     * Output is stored and streamed best effort: a failure to store or stream one line or event is logged (class name
     * only) and does not affect the job or its artifact data.
     */
    private JobListener listener(UUID jobId, SecretMasker masker, ListenerState state) {
        var sequence = new AtomicInteger(0);
        return new JobListener() {
            @Override
            public void onLogLine(String line) {
                var masked = masker.mask(normalizeNewlines(line));
                try {
                    logs.save(new JobLogChunkEntity(jobId, sequence.incrementAndGet(), masked + "\n"));
                } catch (RuntimeException e) {
                    LOG.warn("Storing a log line of job {} failed ({})", jobId, e.getClass().getSimpleName());
                }
                try {
                    hub.publish(jobId, masked);
                } catch (RuntimeException e) {
                    LOG.warn("Streaming a log line of job {} failed ({})", jobId, e.getClass().getSimpleName());
                }
            }

            @Override
            public void onEvent(RunnerEvent event) {
                // first: registers the returned secrets with the masker, so everything below is masked with them
                var artifactData = event.isStats() ? extractSecretOutputs(event.artifactData(), masker, state) : null;
                var masked = new RunnerEvent(event.counter(), event.event(), masker.mask(event.host()),
                        masker.mask(event.task()), event.failed(), masker.mask(normalizeNewlines(event.stdout())),
                        event.created(), null, null);
                if (masked.failed()) {
                    state.firstFailure.compareAndSet(null, masked);
                }
                if (event.isStats()) {
                    // before storing the event: a failing insert must not lose the artifact data
                    state.artifactData.set(limitArtifactData(jobId, masker.maskMap(artifactData)));
                    state.recap.set(recap(event.recap(), masker));
                }
                try {
                    events.save(new JobEventEntity(jobId, masked.counter(), masked.event(), masked.host(),
                            masked.task(), masked.failed(), masked.stdout(), masked.created()));
                } catch (RuntimeException e) {
                    LOG.warn("Storing event {} of job {} failed ({})", masked.counter(), jobId,
                            e.getClass().getSimpleName());
                }
            }
        };
    }

    /**
     * Removes {@link #SECRET_OUTPUTS_KEY} from the artifact data and keeps its values in {@code state} (never
     * stored). All its values are registered with the masker, even if the structure is invalid.
     *
     * @return the artifact data without the reserved key (the same instance if it was not present)
     */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> extractSecretOutputs(Map<String, Object> artifactData, SecretMasker masker,
                                                            ListenerState state) {
        if (artifactData == null || !artifactData.containsKey(SECRET_OUTPUTS_KEY)) {
            return artifactData;
        }
        var stripped = new LinkedHashMap<>(artifactData);
        var raw = stripped.remove(SECRET_OUTPUTS_KEY);
        var leaves = new ArrayList<String>();
        collectStrings(raw, leaves);
        masker.addSecrets(leaves);
        if (raw == null) {
            return stripped;
        }
        var values = new LinkedHashMap<String, String>();
        var valid = raw instanceof Map<?, ?>;
        if (valid) {
            for (var entry : ((Map<Object, Object>) raw).entrySet()) {
                if (!(entry.getKey() instanceof String name) || name.isBlank() || name.length() > 255
                        || !(entry.getValue() instanceof String value)) {
                    valid = false;
                    break;
                }
                values.put(name, value);
            }
        }
        if (valid) {
            state.secretOutputs.set(values);
        } else {
            state.secretOutputsInvalid.set(true);
        }
        return stripped;
    }

    private static void collectStrings(Object value, List<String> target) {
        if (value instanceof String s) {
            target.add(s);
        } else if (value instanceof Map<?, ?> m) {
            m.values().forEach(v -> collectStrings(v, target));
        } else if (value instanceof Collection<?> c) {
            c.forEach(v -> collectStrings(v, target));
        }
    }

    /** Recap as JSON map; host names (keys) are masked like the host of events. */
    private static Map<String, Object> recap(Map<String, HostRecap> recap, SecretMasker masker) {
        if (recap == null) {
            return null;
        }
        var result = new LinkedHashMap<String, Object>();
        recap.forEach((host, counters) -> result.put(masker.mask(host), JSON.convertValue(counters, Map.class)));
        return result;
    }

    private static Map<String, Object> limitArtifactData(UUID jobId, Map<String, Object> artifactData) {
        if (artifactData == null) {
            return null;
        }
        int size;
        try {
            size = JSON.writeValueAsBytes(artifactData).length;
        } catch (Exception e) {
            LOG.warn("Artifact data of job {} cannot be serialized ({}) and is dropped", jobId, e.getClass().getSimpleName());
            return Map.of();
        }
        if (size > MAX_ARTIFACT_BYTES) {
            LOG.warn("Artifact data of job {} exceeds {} bytes and is dropped", jobId, MAX_ARTIFACT_BYTES);
            return Map.of();
        }
        return artifactData;
    }

    private ContainerSpec containerSpec(AnsibleJobEntity job, AnsibleActionDTO action) {
        var jobsProps = this.properties.requireJobs();
        var timeout = action.timeoutMinutes() != null ? action.timeoutMinutes() : jobsProps.defaultTimeoutMinutes();
        var cpus = action.resources() != null && action.resources().cpus() != null ? action.resources().cpus() : jobsProps.defaultCpus();
        var memory = action.resources() != null && action.resources().memoryMb() != null
                ? action.resources().memoryMb() : jobsProps.defaultMemoryMb();
        return new ContainerSpec(job.getImage(),
                List.of("ansible-runner", "run", "/runner", "-p", job.getPlaybook(), "--ident", job.getId().toString(), "-j"),
                Map.of("HOME", "/runner/home"),
                this.properties.requireDocker().jobNetwork(), cpus, memory, jobsProps.containerUid(), jobsProps.containerGid(),
                Duration.ofMinutes(timeout));
    }

    private void checkImageAllowed(String image) {
        if (!this.properties.requireJobs().isImageAllowed(image)) {
            throw new JobPreparationException(AnsibleJobErrorCode.IMAGE_NOT_ALLOWED, "Image '" + image + "' is not allowed");
        }
    }

    /**
     * Decides the final status and stores it with up to {@link #FINAL_SAVE_ATTEMPTS} attempts. Never throws (except
     * {@link Error}s): if the status cannot be stored, the job keeps its previous status in the database and is
     * handled by {@link JobRecovery} after the next restart.
     */
    private void completeFinal(RunState state, AnsibleJobStatus status, AnsibleJobErrorCode code, String message) {
        var job = state.job;
        state.finalStatus = status;
        job.setErrorCode(code);
        job.setErrorMessage(message); // truncated by the entity
        job.setFinishedAt(Instant.now());
        var backoff = this.retryBackoff;
        for (var attempt = 1; ; attempt++) {
            try {
                transition(job, status);
                return;
            } catch (RuntimeException e) {
                if (attempt >= FINAL_SAVE_ATTEMPTS) {
                    LOG.error("Storing final status {} of job {} failed ({}); it is resolved by the recovery after "
                            + "the next restart", status, job.getId(), e.getClass().getSimpleName());
                    return;
                }
                LOG.warn("Storing final status {} of job {} failed ({}), retrying", status, job.getId(),
                        e.getClass().getSimpleName());
            }
            try {
                Thread.sleep(backoff.toMillis());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                // retry once more without waiting, then give up
                backoff = Duration.ZERO;
            }
            backoff = backoff.multipliedBy(2);
        }
    }

    /** Stores the job's new status and its outbox entry atomically. */
    private void transition(AnsibleJobEntity job, AnsibleJobStatus status) {
        job.setStatus(status);
        this.transactions.executeWithoutResult(tx -> {
            this.jobs.save(job);
            this.outbox.save(new OutboxEntryEntity(job.getId(), JobMapper.eventPayload(job), Instant.now()));
        });
    }

    static String normalizeNewlines(String value) {
        return value == null ? null : value.replace("\r\n", "\n").replace("\r", "\n");
    }

    private static String truncate(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }
}
