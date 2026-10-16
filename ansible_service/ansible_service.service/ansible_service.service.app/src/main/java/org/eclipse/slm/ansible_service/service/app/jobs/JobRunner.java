package org.eclipse.slm.ansible_service.service.app.jobs;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.eclipse.slm.ansible_service.api.model.*;
import org.eclipse.slm.ansible_service.service.app.config.AnsibleServiceProperties;
import org.eclipse.slm.ansible_service.service.app.context.JobContextResolver;
import org.eclipse.slm.ansible_service.service.app.context.JobPreparationException;
import org.eclipse.slm.ansible_service.service.app.context.VaultSecretReader;
import org.eclipse.slm.ansible_service.service.app.launcher.*;
import org.eclipse.slm.ansible_service.service.app.persistence.*;
import org.eclipse.slm.ansible_service.service.app.security.JobIdentity;
import org.eclipse.slm.ansible_service.service.app.targets.ExecutionTargets;
import org.eclipse.slm.ansible_service.service.app.targets.ExecutionTargetsRequest;
import org.eclipse.slm.ansible_service.service.app.workspace.PrivateDataDirBuilder;
import org.eclipse.slm.ansible_service.service.app.workspace.RepoFetcher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

/**
 * Executes one job: PREPARING -> RUNNING -> final status.
 *
 * <p>Everything that ends up in the database, SSE streams or job events (log lines, event stdout/task/host, artifact
 * data, error messages) is masked with the job's secrets. Messages of unexpected exceptions are never logged or stored
 * because exceptions of Feign, Vault or Docker can contain tokens.
 */
public class JobRunner {

    private static final Logger LOG = LoggerFactory.getLogger(JobRunner.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    static final int MAX_ARTIFACT_BYTES = 1024 * 1024;
    static final int MAX_FAILURE_STDOUT = 1000;
    static final String LOG_INCOMPLETE_MESSAGE = "Log stream incomplete; artifact data may be missing";

    private final AnsibleJobRepository jobs;
    private final JobEventRepository events;
    private final JobLogChunkRepository logs;
    private final OutboxEntryRepository outbox;
    private final RepoFetcher repoFetcher;
    private final JobContainerLauncher launcher;
    private final LogStreamHub hub;
    private final AnsibleServiceProperties properties;
    private final JobContextResolver contextResolver;
    private final Function<JobIdentity, Function<ExecutionTargetsRequest, ExecutionTargets>> targetsLookupFactory;
    private final Function<JobIdentity, VaultSecretReader> vaultFactory;
    private final PrivateDataDirBuilder dataDirBuilder;
    private final Map<UUID, JobHandle> running = new ConcurrentHashMap<>();
    private final Map<UUID, RunnerEvent> firstFailures = new ConcurrentHashMap<>();

    public JobRunner(AnsibleJobRepository jobs, JobEventRepository events, JobLogChunkRepository logs,
                     OutboxEntryRepository outbox, RepoFetcher repoFetcher, JobContainerLauncher launcher,
                     LogStreamHub hub, AnsibleServiceProperties properties, JobContextResolver contextResolver,
                     Function<JobIdentity, Function<ExecutionTargetsRequest, ExecutionTargets>> targetsLookupFactory,
                     Function<JobIdentity, VaultSecretReader> vaultFactory, PrivateDataDirBuilder dataDirBuilder) {
        this.jobs = jobs;
        this.events = events;
        this.logs = logs;
        this.outbox = outbox;
        this.repoFetcher = repoFetcher;
        this.launcher = launcher;
        this.hub = hub;
        this.properties = properties;
        this.contextResolver = contextResolver;
        this.targetsLookupFactory = targetsLookupFactory;
        this.vaultFactory = vaultFactory;
        this.dataDirBuilder = dataDirBuilder;
    }

    public void run(UUID jobId, AnsibleJobCreateRequest request, JobIdentity identity) {
        var job = this.jobs.findById(jobId).orElseThrow();
        var masker = SecretMasker.none();
        try {
            transition(job, AnsibleJobStatus.PREPARING);
            var action = request.action();
            if (action.tokenAccess()) {
                throw new JobPreparationException(AnsibleJobErrorCode.TOKEN_ACCESS_NOT_SUPPORTED,
                        "tokenAccess is not supported yet");
            }
            checkImageAllowed(job.getImage());

            var context = this.contextResolver.resolve(request, this.targetsLookupFactory.apply(identity),
                    this.vaultFactory.apply(identity));
            masker = new SecretMasker(context.allSecretValues());

            RepoFetcher.FetchedRepo repo;
            try {
                repo = this.repoFetcher.fetch(action.repo(), action.ref(), context.repoUsername(), context.repoPassword());
            } catch (RepoFetcher.RepoFetchException e) {
                // RepoFetchException messages are free of credentials (URL redacted)
                throw new JobPreparationException(AnsibleJobErrorCode.REPO_CLONE_FAILED, masker.mask(e.getMessage()));
            }
            job.setCommitId(repo.commitId());
            var bundle = this.dataDirBuilder.build(jobId, context, repo);

            try {
                this.launcher.ensureImage(job.getImage());
            } catch (RuntimeException e) {
                // Docker messages may contain registry details, only the exception type is reported
                throw new JobPreparationException(AnsibleJobErrorCode.IMAGE_PULL_FAILED,
                        "Image pull failed (" + e.getClass().getSimpleName() + ")");
            }

            var handle = this.launcher.start(jobId, bundle, containerSpec(job, action), listener(jobId, job, masker));
            this.running.put(jobId, handle);
            try {
                job.setContainerId(handle.containerId());
                job.setStartedAt(Instant.now());
                transition(job, AnsibleJobStatus.RUNNING);
            } catch (RuntimeException e) {
                // every started handle must be awaited, otherwise container and log follower are never released
                handle.cancel();
                handle.await();
                throw e;
            }

            finish(job, handle.await(), masker);
        } catch (JobPreparationException e) {
            fail(job, e.getErrorCode(), e.getMessage());
        } catch (IllegalArgumentException e) {
            fail(job, AnsibleJobErrorCode.INVALID_REQUEST, masker.mask(e.getMessage()));
        } catch (Exception e) {
            // never log the exception itself: messages of Feign/Vault/Docker exceptions can contain tokens
            LOG.error("Job {} failed unexpectedly: {}", jobId, e.getClass().getSimpleName());
            fail(job, AnsibleJobErrorCode.INTERNAL_ERROR, "Unexpected error (" + e.getClass().getSimpleName() + ")");
        } finally {
            this.running.remove(jobId);
            this.firstFailures.remove(jobId);
        }
    }

    /**
     * Monitors a job whose container survived a service restart until it ends and sets its final status. The job's
     * secrets are not known any more (they are never persisted), so output cannot be masked: logs, events and
     * artifact data after the restart are discarded (see {@link #resumeListener}).
     */
    public void resume(AnsibleJobEntity job, JobHandle handle) {
        this.running.put(job.getId(), handle);
        try {
            finishResumed(job, handle.await());
        } finally {
            this.running.remove(job.getId());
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

    public boolean cancel(UUID jobId) {
        var handle = this.running.get(jobId);
        if (handle == null) {
            return false;
        }
        handle.cancel();
        return true;
    }

    /** Called after {@link JobHandle#await()}: no listener callbacks happen any more. */
    private void finish(AnsibleJobEntity job, JobHandle.Result result, SecretMasker masker) {
        switch (result.outcome()) {
            case TIMED_OUT -> complete(job, AnsibleJobStatus.TIMED_OUT, null, "Job exceeded its timeout");
            case CANCELED -> complete(job, AnsibleJobStatus.CANCELED, null, null);
            case COMPLETED -> {
                if (result.exitCode() == 0) {
                    String message = null;
                    if (!result.logComplete()) {
                        // not FAILED: the playbook succeeded, failing would make callers run it again
                        LOG.warn("Job {} succeeded but its log stream is incomplete; artifact data may be missing",
                                job.getId());
                        message = LOG_INCOMPLETE_MESSAGE;
                    }
                    complete(job, AnsibleJobStatus.SUCCESSFUL, null, message);
                } else {
                    complete(job, AnsibleJobStatus.FAILED, AnsibleJobErrorCode.PLAYBOOK_FAILED,
                            masker.mask(failureSummary(job.getId(), result.exitCode())));
                }
            }
        }
    }

    private void finishResumed(AnsibleJobEntity job, JobHandle.Result result) {
        switch (result.outcome()) {
            case TIMED_OUT -> complete(job, AnsibleJobStatus.TIMED_OUT, null, "Job exceeded its timeout");
            case CANCELED -> complete(job, AnsibleJobStatus.CANCELED, null, null);
            case COMPLETED -> {
                if (result.exitCode() == 0) {
                    LOG.warn("Job {} resumed after restart: logs, events and artifact data after the restart are not available",
                            job.getId());
                    complete(job, AnsibleJobStatus.SUCCESSFUL, null, null);
                } else {
                    complete(job, AnsibleJobStatus.FAILED, AnsibleJobErrorCode.PLAYBOOK_FAILED,
                            "Job finished after service restart with exit code " + result.exitCode()
                                    + "; logs are not available");
                }
            }
        }
    }

    /** Already masked: built from masked events only. */
    private String failureSummary(UUID jobId, int exitCode) {
        var failure = this.firstFailures.get(jobId);
        if (failure != null) {
            return "Task '" + failure.task() + "' failed on host '" + failure.host() + "': "
                    + truncate(failure.stdout(), MAX_FAILURE_STDOUT);
        }
        return "ansible-runner exited with code " + exitCode;
    }

    private JobListener listener(UUID jobId, AnsibleJobEntity job, SecretMasker masker) {
        var sequence = new AtomicInteger(0);
        return new JobListener() {
            @Override
            public void onLogLine(String line) {
                var masked = masker.mask(normalizeNewlines(line));
                logs.save(new JobLogChunkEntity(jobId, sequence.incrementAndGet(), masked + "\n"));
                hub.publish(jobId, masked);
            }

            @Override
            public void onEvent(RunnerEvent event) {
                var masked = new RunnerEvent(event.counter(), event.event(), masker.mask(event.host()),
                        masker.mask(event.task()), event.failed(), masker.mask(normalizeNewlines(event.stdout())),
                        event.created(), null, null);
                if (masked.failed()) {
                    firstFailures.putIfAbsent(jobId, masked);
                }
                events.save(new JobEventEntity(jobId, masked.counter(), masked.event(), masked.host(), masked.task(),
                        masked.failed(), masked.stdout(), masked.created()));
                if (event.isStats()) {
                    job.setArtifactData(limitArtifactData(jobId, masker.maskMap(event.artifactData())));
                    job.setRecap(recap(event.recap(), masker));
                }
            }
        };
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
        var jobsProps = this.properties.jobs();
        var timeout = action.timeoutMinutes() != null ? action.timeoutMinutes() : jobsProps.defaultTimeoutMinutes();
        var cpus = action.resources() != null && action.resources().cpus() != null ? action.resources().cpus() : jobsProps.defaultCpus();
        var memory = action.resources() != null && action.resources().memoryMb() != null
                ? action.resources().memoryMb() : jobsProps.defaultMemoryMb();
        return new ContainerSpec(job.getImage(),
                List.of("ansible-runner", "run", "/runner", "-p", job.getPlaybook(), "--ident", job.getId().toString(), "-j"),
                Map.of("HOME", "/runner/home"),
                this.properties.docker().jobNetwork(), cpus, memory, jobsProps.containerUid(), jobsProps.containerGid(),
                Duration.ofMinutes(timeout));
    }

    private void checkImageAllowed(String image) {
        var allowed = this.properties.jobs().allowedImagePrefixes();
        if (!allowed.isEmpty() && allowed.stream().noneMatch(image::startsWith)) {
            throw new JobPreparationException(AnsibleJobErrorCode.IMAGE_NOT_ALLOWED, "Image '" + image + "' is not allowed");
        }
    }

    private void fail(AnsibleJobEntity job, AnsibleJobErrorCode code, String message) {
        complete(job, AnsibleJobStatus.FAILED, code, message);
    }

    private void complete(AnsibleJobEntity job, AnsibleJobStatus status, AnsibleJobErrorCode code, String message) {
        job.setErrorCode(code);
        job.setErrorMessage(message); // truncated by the entity
        job.setFinishedAt(Instant.now());
        transition(job, status);
        this.hub.complete(job.getId(), status.name());
    }

    private void transition(AnsibleJobEntity job, AnsibleJobStatus status) {
        job.setStatus(status);
        this.jobs.save(job);
        this.outbox.save(new OutboxEntryEntity(job.getId(), JobMapper.eventPayload(job), Instant.now()));
    }

    static String normalizeNewlines(String value) {
        return value == null ? null : value.replace("\r\n", "\n").replace("\r", "\n");
    }

    private static String truncate(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }
}
