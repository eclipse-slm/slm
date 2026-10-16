package org.eclipse.slm.ansible_service.service.app.jobs;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.eclipse.slm.ansible_service.api.model.*;
import org.eclipse.slm.ansible_service.service.app.config.AnsibleServiceProperties;
import org.eclipse.slm.ansible_service.service.app.persistence.*;
import org.eclipse.slm.ansible_service.service.app.security.JobIdentity;
import org.eclipse.slm.ansible_service.service.app.workspace.RepoFetcher;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class JobService {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final AnsibleJobRepository jobs;
    private final OutboxEntryRepository outbox;
    private final JobRunner runner;
    private final TaskExecutor executor;
    private final AnsibleServiceProperties properties;

    public JobService(AnsibleJobRepository jobs, OutboxEntryRepository outbox, JobRunner runner,
                      @Qualifier("ansibleJobExecutor") TaskExecutor executor, AnsibleServiceProperties properties) {
        this.jobs = jobs;
        this.outbox = outbox;
        this.runner = runner;
        this.executor = executor;
        this.properties = properties;
    }

    /**
     * Stores a new PENDING job of the identity's issuer and subject and schedules its execution.
     *
     * @throws IllegalArgumentException if the request is invalid (mapped to HTTP 400); nothing is stored then
     */
    public AnsibleJobEntity create(AnsibleJobCreateRequest request, JobIdentity identity) {
        validate(request);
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
        job.setImage(action.image() == null || action.image().isBlank() ? this.properties.jobs().defaultImage() : action.image());
        job.setResourceId(request.resourceId());
        job.setServiceName(request.serviceName());
        if (request.correlation() != null) {
            job.setCorrelationType(request.correlation().type());
            job.setCorrelationId(request.correlation().id());
        }
        job.setRequestJson(requestJsonWithoutSecrets(request));
        job.setCreatedAt(Instant.now());
        this.jobs.save(job);
        this.outbox.save(new OutboxEntryEntity(job.getId(), JobMapper.eventPayload(job), Instant.now()));

        this.executor.execute(() -> this.runner.run(job.getId(), request, identity));
        return job;
    }

    /** Jobs of the given issuer: all of them for admins of that issuer, otherwise only the subject's own. */
    public List<AnsibleJobEntity> list(String subject, String issuer, boolean admin) {
        return admin
                ? this.jobs.findByOwnerIssuerOrderByCreatedAtDesc(issuer)
                : this.jobs.findByOwnerIssuerAndOwnerOrderByCreatedAtDesc(issuer, subject);
    }

    public boolean cancel(AnsibleJobEntity job) {
        if (job.getStatus().isFinal()) {
            return false;
        }
        return this.runner.cancel(job.getId());
    }

    private static void validate(AnsibleJobCreateRequest request) {
        if (request == null || request.action() == null) {
            throw new IllegalArgumentException("action is required");
        }
        var action = request.action();
        if (isBlank(action.repo()) || isBlank(action.ref()) || isBlank(action.playbook())) {
            throw new IllegalArgumentException("action.repo, action.ref and action.playbook are required");
        }
        RepoFetcher.validateRepoUrl(action.repo(), RepoFetcher.Options.defaults());
        if (action.playbook().contains("..") || action.playbook().startsWith("/")) {
            throw new IllegalArgumentException("action.playbook must be a relative path inside the repository");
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
