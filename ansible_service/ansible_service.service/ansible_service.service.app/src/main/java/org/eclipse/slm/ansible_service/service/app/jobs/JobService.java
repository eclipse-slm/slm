package org.eclipse.slm.ansible_service.service.app.jobs;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.eclipse.slm.ansible_service.api.model.*;
import org.eclipse.slm.ansible_service.service.app.config.AnsibleServiceProperties;
import org.eclipse.slm.ansible_service.service.app.context.JobContextResolver;
import org.eclipse.slm.ansible_service.service.app.context.JobPreparationException;
import org.eclipse.slm.ansible_service.service.app.context.ResolvedJobContext;
import org.eclipse.slm.ansible_service.service.app.context.VaultSecretReader;
import org.eclipse.slm.ansible_service.service.app.persistence.*;
import org.eclipse.slm.ansible_service.service.app.security.JobIdentity;
import org.eclipse.slm.ansible_service.service.app.targets.ExecutionTargets;
import org.eclipse.slm.ansible_service.service.app.targets.ExecutionTargetsRequest;
import org.eclipse.slm.ansible_service.service.app.workspace.ExtraVarsBuilder;
import org.eclipse.slm.ansible_service.service.app.workspace.RepoFetcher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.transaction.support.TransactionOperations;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

/**
 * Creates, lists and cancels jobs.
 *
 * <p>The job's context (execution targets of resource management, credentials and secrets from Vault) is resolved
 * synchronously in {@link #create}, with the caller's identity while its token is fresh, before anything is stored.
 * The resolved context is only held in memory ({@link PreparedContexts}) until {@link JobRunner#run} takes it.
 * Created by {@code JobBeans}.
 */
public class JobService {

    private static final Logger LOG = LoggerFactory.getLogger(JobService.class);
    private static final ObjectMapper JSON = new ObjectMapper();

    static final int MAX_REPO_LENGTH = 1000;
    static final int MAX_TEXT_LENGTH = 255;
    static final int MAX_IMAGE_LENGTH = 512;
    static final int MAX_VARS_BYTES = 256 * 1024;
    static final int MAX_SECRET_VARS = 100;
    static final String QUEUE_FULL_MESSAGE = "Job queue full";

    private final AnsibleJobRepository jobs;
    private final OutboxEntryRepository outbox;
    private final JobRunner runner;
    private final TaskExecutor executor;
    private final AnsibleServiceProperties properties;
    private final TransactionOperations transactions;
    private final JobContextResolver contextResolver;
    private final Function<JobIdentity, Function<ExecutionTargetsRequest, ExecutionTargets>> targetsLookupFactory;
    private final Function<JobIdentity, VaultSecretReader> vaultFactory;
    private final PreparedContexts preparedContexts;

    /**
     * @param executor             executor of the jobs ({@code ansibleJobExecutor})
     * @param targetsLookupFactory execution targets lookup of resource management, authenticated as the identity
     * @param vaultFactory         Vault access of the identity
     */
    public JobService(AnsibleJobRepository jobs, OutboxEntryRepository outbox, JobRunner runner, TaskExecutor executor,
                      AnsibleServiceProperties properties, TransactionOperations transactions,
                      JobContextResolver contextResolver,
                      Function<JobIdentity, Function<ExecutionTargetsRequest, ExecutionTargets>> targetsLookupFactory,
                      Function<JobIdentity, VaultSecretReader> vaultFactory, PreparedContexts preparedContexts) {
        this.jobs = jobs;
        this.outbox = outbox;
        this.runner = runner;
        this.executor = executor;
        this.properties = properties;
        this.transactions = transactions;
        this.contextResolver = contextResolver;
        this.targetsLookupFactory = targetsLookupFactory;
        this.vaultFactory = vaultFactory;
        this.preparedContexts = preparedContexts;
    }

    /**
     * Resolves the job's context with the identity, stores a new PENDING job of the identity's issuer and subject and
     * schedules its execution.
     *
     * @throws IllegalArgumentException if the request is invalid (mapped to HTTP 400); nothing is stored then
     * @throws JobRejectedException     if the context cannot be resolved (status by error code); nothing is stored then
     * @throws JobQueueFullException    if the job cannot be queued (mapped to HTTP 503); the job is stored as FAILED
     */
    public AnsibleJobEntity create(AnsibleJobCreateRequest request, JobIdentity identity) {
        validate(request);
        var context = resolveContext(request, identity);
        var action = request.action();
        var job = new AnsibleJobEntity();
        job.setId(UUID.randomUUID());
        job.setOwnerIssuer(identity.issuer());
        job.setOwner(identity.subject());
        job.setSystemJob(identity.system());
        job.setStatus(AnsibleJobStatus.PENDING);
        job.setRepo(action.repo());
        job.setRef(action.ref());
        job.setPlaybook(action.playbook());
        job.setImage(isBlank(action.image()) ? this.properties.requireJobs().defaultImage() : action.image());
        job.setResourceId(request.resourceId());
        job.setServiceName(request.serviceName());
        if (request.correlation() != null) {
            job.setCorrelationType(request.correlation().type());
            job.setCorrelationId(request.correlation().id());
        }
        job.setRequestJson(requestJsonWithoutSecrets(request));
        job.setCreatedAt(Instant.now());
        saveWithEvent(job);

        var jobId = job.getId();
        // before scheduling: the task may start right away
        this.preparedContexts.put(jobId, context);
        try {
            this.runner.register(jobId);
            this.executor.execute(() -> this.runner.run(jobId, request));
        } catch (TaskRejectedException e) {
            this.preparedContexts.discard(jobId);
            this.runner.unregister(jobId);
            rejectQueueFull(job);
        } catch (RuntimeException | Error e) {
            // the job stays PENDING and is failed by the recovery after the next restart
            this.preparedContexts.discard(jobId);
            this.runner.unregister(jobId);
            throw e;
        }
        return job;
    }

    /**
     * Resolves the context synchronously, i.e. with the caller's fresh token.
     *
     * @throws JobRejectedException with the error code of the resolver, {@code INVALID_REQUEST} for an
     *                              {@link IllegalArgumentException} of the resolver or {@code INTERNAL_ERROR}
     */
    private ResolvedJobContext resolveContext(AnsibleJobCreateRequest request, JobIdentity identity) {
        try {
            return this.contextResolver.resolve(request, this.targetsLookupFactory.apply(identity),
                    this.vaultFactory.apply(identity), identity.system());
        } catch (JobPreparationException e) {
            // the message is sanitized, but is not logged anyway: only the error code
            LOG.info("Job of '{}' rejected: context could not be resolved ({})", identity.subject(), e.getErrorCode());
            throw new JobRejectedException(e.getErrorCode(), e.getMessage());
        } catch (IllegalArgumentException e) {
            // own validation of the resolver; its messages never contain secret values
            LOG.info("Job of '{}' rejected: invalid request", identity.subject());
            throw new JobRejectedException(AnsibleJobErrorCode.INVALID_REQUEST, e.getMessage());
        } catch (RuntimeException e) {
            // never log the exception itself: messages of Feign/Vault exceptions can contain tokens
            LOG.error("Resolving the context of a job of '{}' failed unexpectedly: {}", identity.subject(),
                    e.getClass().getSimpleName());
            throw new JobRejectedException(AnsibleJobErrorCode.INTERNAL_ERROR,
                    "Unexpected error (" + e.getClass().getSimpleName() + ")");
        }
    }

    /** Jobs of the given issuer: all of them for admins of that issuer, otherwise only the subject's own. */
    public List<AnsibleJobEntity> list(String subject, String issuer, boolean admin) {
        return admin
                ? this.jobs.findByOwnerIssuerOrderByCreatedAtDesc(issuer)
                : this.jobs.findByOwnerIssuerAndOwnerOrderByCreatedAtDesc(issuer, subject);
    }

    /**
     * Requests cancellation of a non-final job (PENDING, PREPARING or RUNNING).
     *
     * @return {@code false} if the job is final or not executed by this service instance
     */
    public boolean cancel(AnsibleJobEntity job) {
        if (job.getStatus().isFinal()) {
            return false;
        }
        return this.runner.cancel(job.getId());
    }

    private void rejectQueueFull(AnsibleJobEntity job) {
        LOG.warn("Job {} rejected: job queue full", job.getId());
        job.setStatus(AnsibleJobStatus.FAILED);
        job.setErrorCode(AnsibleJobErrorCode.DEPENDENCY_UNAVAILABLE);
        job.setErrorMessage(QUEUE_FULL_MESSAGE);
        job.setFinishedAt(Instant.now());
        try {
            saveWithEvent(job);
        } catch (RuntimeException e) {
            // stays PENDING and is failed by the recovery after the next restart
            LOG.error("Storing rejected job {} failed ({})", job.getId(), e.getClass().getSimpleName());
        }
        throw new JobQueueFullException(job.getId());
    }

    /** Stores the job and its outbox entry atomically. */
    private void saveWithEvent(AnsibleJobEntity job) {
        this.transactions.executeWithoutResult(tx -> {
            this.jobs.save(job);
            this.outbox.save(new OutboxEntryEntity(job.getId(), JobMapper.eventPayload(job), Instant.now()));
        });
    }

    private void validate(AnsibleJobCreateRequest request) {
        if (request == null || request.action() == null) {
            throw new IllegalArgumentException("action is required");
        }
        var action = request.action();
        var limits = this.properties.requireJobs();
        if (isBlank(action.repo()) || isBlank(action.ref()) || isBlank(action.playbook())) {
            throw new IllegalArgumentException("action.repo, action.ref and action.playbook are required");
        }
        maxLength(action.repo(), MAX_REPO_LENGTH, "action.repo");
        maxLength(action.ref(), MAX_TEXT_LENGTH, "action.ref");
        maxLength(action.playbook(), MAX_TEXT_LENGTH, "action.playbook");
        maxLength(action.image(), MAX_IMAGE_LENGTH, "action.image");
        maxLength(request.serviceName(), MAX_TEXT_LENGTH, "serviceName");
        if (request.correlation() != null) {
            maxLength(request.correlation().type(), MAX_TEXT_LENGTH, "correlation.type");
            maxLength(request.correlation().id(), MAX_TEXT_LENGTH, "correlation.id");
        }
        RepoFetcher.validateRepoUrl(action.repo(), RepoFetcher.Options.defaults());
        var playbook = action.playbook();
        if (playbook.contains("..") || playbook.startsWith("/") || playbook.contains("\\")
                || playbook.indexOf('\0') >= 0 || playbook.startsWith("-")) {
            throw new IllegalArgumentException("action.playbook must be a relative path inside the repository");
        }
        if (!isBlank(action.image()) && !limits.isImageAllowed(action.image())) {
            throw new IllegalArgumentException("action.image is not allowed");
        }
        if (action.timeoutMinutes() != null
                && (action.timeoutMinutes() < 1 || action.timeoutMinutes() > limits.maxTimeoutMinutes())) {
            throw new IllegalArgumentException(
                    "action.timeoutMinutes must be between 1 and " + limits.maxTimeoutMinutes());
        }
        var resources = action.resources();
        if (resources != null) {
            if (resources.cpus() != null && !(resources.cpus() > 0 && resources.cpus() <= limits.maxCpus())) {
                throw new IllegalArgumentException("action.resources.cpus must be > 0 and <= " + limits.maxCpus());
            }
            if (resources.memoryMb() != null && (resources.memoryMb() <= 0 || resources.memoryMb() > limits.maxMemoryMb())) {
                throw new IllegalArgumentException(
                        "action.resources.memoryMb must be > 0 and <= " + limits.maxMemoryMb());
            }
        }
        if (request.resourceId() != null && (action.connectionTypes() == null || action.connectionTypes().isEmpty())) {
            // resource management would return no host: the playbook would run against an empty inventory
            throw new IllegalArgumentException("action.connectionTypes must not be empty when resourceId is set");
        }
        if (request.vars() != null) {
            ExtraVarsBuilder.validateVariableNames(request.vars().keySet());
        }
        if (request.vars() != null && serializedSize(request.vars()) > MAX_VARS_BYTES) {
            throw new IllegalArgumentException("vars must not exceed " + MAX_VARS_BYTES + " bytes as JSON");
        }
        if (request.secretVars() != null && request.secretVars().size() > MAX_SECRET_VARS) {
            throw new IllegalArgumentException("secretVars must not contain more than " + MAX_SECRET_VARS + " entries");
        }
    }

    private static void maxLength(String value, int max, String field) {
        if (value != null && value.length() > max) {
            throw new IllegalArgumentException(field + " must not be longer than " + max + " characters");
        }
    }

    private static int serializedSize(Object value) {
        try {
            return JSON.writeValueAsString(value).getBytes(StandardCharsets.UTF_8).length;
        } catch (Exception e) {
            // user input: no cause, no message
            throw new IllegalArgumentException("vars cannot be serialized (" + e.getClass().getSimpleName() + ")");
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static String requestJsonWithoutSecrets(AnsibleJobCreateRequest request) {
        try {
            return JSON.writeValueAsString(new AnsibleJobCreateRequest(request.action(), request.resourceId(),
                    request.serviceName(), request.vars(), null, request.correlation()));
        } catch (Exception e) {
            // the request is user input: no cause, no message
            throw new IllegalArgumentException("Request cannot be serialized (" + e.getClass().getSimpleName() + ")");
        }
    }
}
