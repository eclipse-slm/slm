package org.eclipse.slm.ansible_service.service.app.jobs;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.eclipse.slm.ansible_service.api.model.*;
import org.eclipse.slm.ansible_service.service.app.config.AnsibleServiceProperties;
import org.eclipse.slm.ansible_service.service.app.context.JobContextResolver;
import org.eclipse.slm.ansible_service.service.app.context.JobPreparationException;
import org.eclipse.slm.ansible_service.service.app.context.ResolvedJobContext;
import org.eclipse.slm.ansible_service.service.app.context.SecretOutputs;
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
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.transaction.support.TransactionOperations;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;

/**
 * Creates, lists and cancels jobs.
 *
 * <p>The job's context (execution targets of resource management, credentials and secrets from Vault) is resolved
 * synchronously in {@link #create}, with the caller's identity while its token is fresh, before anything is stored.
 * The resolution runs on the bounded {@code ansibleResolveExecutor} ({@code jobs.max-concurrent-resolutions} at a
 * time, nothing queued) within {@code jobs.resolve-timeout-seconds}, so slow or hanging dependencies cannot tie up
 * an unbounded number of request threads. The resolved context is only held in memory ({@link PreparedContexts})
 * until {@link JobRunner#run} takes it. Created by {@code JobBeans}.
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
    static final String TOKEN_ACCESS_NOT_SUPPORTED_MESSAGE = "tokenAccess is not supported yet";
    static final String RESOLVE_TIMEOUT_MESSAGE = "Resolving the job context timed out";
    static final String TOO_MANY_RESOLUTIONS_MESSAGE = "Too many concurrent job submissions";

    private final AnsibleJobRepository jobs;
    private final OutboxEntryRepository outbox;
    private final JobRunner runner;
    private final TaskExecutor executor;
    private final ExecutorService resolveExecutor;
    private final AnsibleServiceProperties properties;
    private final TransactionOperations transactions;
    private final JobContextResolver contextResolver;
    private final Function<JobIdentity, Function<ExecutionTargetsRequest, ExecutionTargets>> targetsLookupFactory;
    private final Function<JobIdentity, VaultSecretReader> vaultFactory;
    private final PreparedContexts preparedContexts;
    private final SecretOutputs secretOutputs;

    /**
     * @param executor             executor of the jobs ({@code ansibleJobExecutor})
     * @param resolveExecutor      bounded executor of the context resolution ({@code ansibleResolveExecutor}); rejects
     *                             submissions when saturated
     * @param targetsLookupFactory execution targets lookup of resource management, authenticated as the identity
     * @param vaultFactory         Vault access of the identity
     */
    public JobService(AnsibleJobRepository jobs, OutboxEntryRepository outbox, JobRunner runner, TaskExecutor executor,
                      ExecutorService resolveExecutor, AnsibleServiceProperties properties,
                      TransactionOperations transactions,
                      JobContextResolver contextResolver,
                      Function<JobIdentity, Function<ExecutionTargetsRequest, ExecutionTargets>> targetsLookupFactory,
                      Function<JobIdentity, VaultSecretReader> vaultFactory, PreparedContexts preparedContexts) {
        this(jobs, outbox, runner, executor, resolveExecutor, properties, transactions, contextResolver,
                targetsLookupFactory, vaultFactory, preparedContexts,
                new SecretOutputs(properties.security() == null ? List.of()
                        : properties.security().secretOutputPrefixes()));
    }

    /** @param secretOutputs validation and writing of the jobs' {@code secretOutputPath} */
    public JobService(AnsibleJobRepository jobs, OutboxEntryRepository outbox, JobRunner runner, TaskExecutor executor,
                      ExecutorService resolveExecutor, AnsibleServiceProperties properties,
                      TransactionOperations transactions,
                      JobContextResolver contextResolver,
                      Function<JobIdentity, Function<ExecutionTargetsRequest, ExecutionTargets>> targetsLookupFactory,
                      Function<JobIdentity, VaultSecretReader> vaultFactory, PreparedContexts preparedContexts,
                      SecretOutputs secretOutputs) {
        this.jobs = jobs;
        this.outbox = outbox;
        this.runner = runner;
        this.executor = executor;
        this.resolveExecutor = resolveExecutor;
        this.properties = properties;
        this.transactions = transactions;
        this.contextResolver = contextResolver;
        this.targetsLookupFactory = targetsLookupFactory;
        this.vaultFactory = vaultFactory;
        this.preparedContexts = preparedContexts;
        this.secretOutputs = secretOutputs;
    }

    /**
     * Resolves the job's context with the identity, stores a new PENDING job of the identity's issuer and subject and
     * schedules its execution.
     *
     * @throws IllegalArgumentException if the request is invalid (mapped to HTTP 400); nothing is stored then
     * @throws JobRejectedException     if {@code tokenAccess} is requested (checked first), the context cannot be
     *                                  resolved in time or too many contexts are being resolved (status by error
     *                                  code); nothing is stored then
     * @throws JobQueueFullException    if the job cannot be queued (mapped to HTTP 503): without job id if the queue
     *                                  is already full before resolving (nothing stored), otherwise the job is stored
     *                                  as FAILED
     */
    public AnsibleJobEntity create(AnsibleJobCreateRequest request, JobIdentity identity) {
        if (request != null && request.action() != null && request.action().tokenAccess()) {
            // before any resolution: the job's token must not be handed to resource management or Vault in vain
            LOG.info("Job of '{}' rejected: tokenAccess is not supported", identity.subject());
            throw new JobRejectedException(AnsibleJobErrorCode.TOKEN_ACCESS_NOT_SUPPORTED,
                    TOKEN_ACCESS_NOT_SUPPORTED_MESSAGE);
        }
        validate(request);
        if (isJobQueueFull()) {
            // cheap pre-check: do not resolve (and load resource management / Vault) for a job that cannot be queued
            LOG.warn("Job of '{}' rejected before resolving: job queue full", identity.subject());
            throw new JobQueueFullException(null);
        }
        // before the resolution: no dependency is called for a request with an unusable secretOutputPath
        var outputTarget = parseOutputTarget(request, identity);
        var vault = this.vaultFactory.apply(identity);
        var context = resolveContext(request, identity, vault, outputTarget);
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
        job.setResourceIds(request.targets() == null ? null
                : request.targets().stream().map(AnsibleJobTargetDTO::resourceId).toList());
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
        if (outputTarget != null) {
            this.preparedContexts.putOutputWriter(jobId, this.secretOutputs.writer(outputTarget, vault));
        }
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
     * Whether the job executor's queue has no remaining capacity, i.e. a job would be rejected right now. Only a
     * pre-check: a {@link TaskRejectedException} on scheduling is still handled.
     */
    private boolean isJobQueueFull() {
        if (this.executor instanceof ThreadPoolTaskExecutor pool) {
            try {
                return pool.getThreadPoolExecutor().getQueue().remainingCapacity() == 0;
            } catch (IllegalStateException e) {
                return false; // not initialized: scheduling decides
            }
        }
        return false;
    }

    /**
     * Resolves the context synchronously, i.e. with the caller's fresh token, on the bounded resolve executor and
     * within {@code jobs.resolve-timeout-seconds}.
     *
     * @throws JobRejectedException with the error code of the resolver, {@code DEPENDENCY_UNAVAILABLE} if the
     *                              resolution timed out or too many resolutions are running, or {@code INTERNAL_ERROR}
     *                              for any other exception (including {@link IllegalArgumentException}s from deep
     *                              inside Feign, Vault or Jackson: neither a problem of the request nor safe messages)
     */
    private ResolvedJobContext resolveContext(AnsibleJobCreateRequest request, JobIdentity identity,
                                              VaultSecretReader vault, SecretOutputs.Target outputTarget) {
        Future<ResolvedJobContext> resolution;
        try {
            resolution = this.resolveExecutor.submit(() -> {
                var resolved = this.contextResolver.resolve(request, this.targetsLookupFactory.apply(identity), vault,
                        identity.system());
                if (outputTarget != null) {
                    // log in now: the job's token may have expired when the job finishes and writes its outputs
                    this.secretOutputs.writer(outputTarget, vault).authenticate();
                }
                return resolved;
            });
        } catch (RejectedExecutionException e) {
            LOG.warn("Job of '{}' rejected: too many concurrent job context resolutions", identity.subject());
            throw new JobRejectedException(AnsibleJobErrorCode.DEPENDENCY_UNAVAILABLE, TOO_MANY_RESOLUTIONS_MESSAGE);
        }
        try {
            return resolution.get(this.properties.requireJobs().resolveTimeoutSeconds(), TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            resolution.cancel(true);
            LOG.warn("Job of '{}' rejected: resolving its context timed out", identity.subject());
            throw new JobRejectedException(AnsibleJobErrorCode.DEPENDENCY_UNAVAILABLE, RESOLVE_TIMEOUT_MESSAGE);
        } catch (InterruptedException e) {
            resolution.cancel(true);
            Thread.currentThread().interrupt();
            throw unexpected(identity, e);
        } catch (ExecutionException e) {
            throw classify(identity, e.getCause());
        } catch (CancellationException e) {
            throw unexpected(identity, e);
        }
    }

    private SecretOutputs.Target parseOutputTarget(AnsibleJobCreateRequest request, JobIdentity identity) {
        try {
            return this.secretOutputs.parse(request.secretOutputPath());
        } catch (JobPreparationException e) {
            LOG.info("Job of '{}' rejected: secretOutputPath ({})", identity.subject(), e.getErrorCode());
            throw new JobRejectedException(e.getErrorCode(), e.getMessage());
        }
    }

    private static RuntimeException classify(JobIdentity identity, Throwable error) {
        if (error instanceof JobPreparationException e) {
            // the message is sanitized, but is not logged anyway: only the error code
            LOG.info("Job of '{}' rejected: context could not be resolved ({})", identity.subject(), e.getErrorCode());
            return new JobRejectedException(e.getErrorCode(), e.getMessage());
        }
        if (error instanceof Error e) {
            throw e;
        }
        return unexpected(identity, error);
    }

    /** Never logs or exposes the exception itself: messages of Feign/Vault exceptions can contain tokens. */
    private static JobRejectedException unexpected(JobIdentity identity, Throwable error) {
        var name = error == null ? "unknown" : error.getClass().getSimpleName();
        LOG.error("Resolving the context of a job of '{}' failed unexpectedly: {}", identity.subject(), name);
        return new JobRejectedException(AnsibleJobErrorCode.INTERNAL_ERROR, "Unexpected error (" + name + ")");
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
        var targets = request.targets();
        if (targets != null && !targets.isEmpty()) {
            if (action.connectionTypes() == null || action.connectionTypes().isEmpty()) {
                // resource management would return no host: the playbook would run against an empty inventory
                throw new IllegalArgumentException("action.connectionTypes must not be empty when targets are set");
            }
            if (targets.size() > limits.maxResources()) {
                throw new IllegalArgumentException(
                        "targets must not contain more than " + limits.maxResources() + " entries");
            }
            var seen = new java.util.HashSet<UUID>();
            for (var target : targets) {
                if (target == null || target.resourceId() == null) {
                    throw new IllegalArgumentException("targets must not contain null or entries without resourceId");
                }
                if (!seen.add(target.resourceId())) {
                    throw new IllegalArgumentException("targets must not contain duplicate resources");
                }
                if (target.groups() != null) {
                    for (var group : target.groups()) {
                        if (group == null || group.isBlank()) {
                            throw new IllegalArgumentException("targets[].groups must not contain null or blank entries");
                        }
                        maxLength(group, MAX_TEXT_LENGTH, "targets[].groups entry");
                    }
                }
            }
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
            return JSON.writeValueAsString(new AnsibleJobCreateRequest(request.action(), request.targets(),
                    request.serviceName(), request.vars(), null, request.correlation(), request.secretOutputPath()));
        } catch (Exception e) {
            // the request is user input: no cause, no message
            throw new IllegalArgumentException("Request cannot be serialized (" + e.getClass().getSimpleName() + ")");
        }
    }
}
