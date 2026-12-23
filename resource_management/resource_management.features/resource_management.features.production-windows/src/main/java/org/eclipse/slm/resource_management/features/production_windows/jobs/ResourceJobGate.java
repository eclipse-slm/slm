package org.eclipse.slm.resource_management.features.production_windows.jobs;

import org.eclipse.slm.common.access.AccessMode;
import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.resource_management.common.change_plans.ResourceChangePlan;
import org.eclipse.slm.resource_management.common.jobguard.ChangeControlClient;
import org.eclipse.slm.resource_management.common.jobguard.RequesterRights;
import org.eclipse.slm.resource_management.common.jobguard.ResourceChangeApprovals;
import org.eclipse.slm.resource_management.common.jobguard.ResourceOperation;
import org.eclipse.slm.resource_management.common.jobguard.ResourceUnderChangeControlException;
import org.eclipse.slm.resource_management.common.production_windows.ProductionWindowState;
import org.eclipse.slm.resource_management.features.production_windows.ProductionWindows;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Entry of the production windows for jobs of the resource management. The REST controllers ask {@link #gate} after
 * access, roles and change control were checked: if a resource the job changes has a closed window, the job is stored
 * and {@link GatedResourceJobRunner} starts it when all windows are open at the same time.
 */
@Component
public class ResourceJobGate {

    private static final Logger LOG = LoggerFactory.getLogger(ResourceJobGate.class);

    /** Type of the change plans of single jobs, see {@link #targetRefOf}. */
    public static final String PLAN_TYPE = "resource-job";

    /** A job nobody approved by then is dropped. */
    static final Duration APPROVAL_TIMEOUT = Duration.ofDays(30);

    /** Time to start an approved job without production window, e.g. while Keycloak cannot be asked. */
    static final Duration START_TIMEOUT = Duration.ofHours(1);

    private final ProductionWindows productionWindows;
    private final GatedResourceJobJpaRepository repository;
    private final ObjectMapper objectMapper;
    private final GatedResourceJobNotifications notifications;
    private final RequesterRights requesterRights;
    private final ChangeControlClient changeControlClient;
    private final ResourceChangeApprovals approvals;
    private final GatedResourceJobPayloads payloads;
    private final Clock clock;

    @Autowired
    public ResourceJobGate(ProductionWindows productionWindows, GatedResourceJobJpaRepository repository,
                           ObjectMapper objectMapper, GatedResourceJobNotifications notifications,
                           RequesterRights requesterRights, ChangeControlClient changeControlClient,
                           ResourceChangeApprovals approvals, GatedResourceJobPayloads payloads) {
        this(productionWindows, repository, objectMapper, notifications, requesterRights, changeControlClient,
                approvals, payloads, Clock.systemUTC());
    }

    ResourceJobGate(ProductionWindows productionWindows, GatedResourceJobJpaRepository repository,
                    ObjectMapper objectMapper, GatedResourceJobNotifications notifications,
                    RequesterRights requesterRights, ChangeControlClient changeControlClient,
                    ResourceChangeApprovals approvals, GatedResourceJobPayloads payloads, Clock clock) {
        this.productionWindows = productionWindows;
        this.repository = repository;
        this.objectMapper = objectMapper;
        this.notifications = notifications;
        this.requesterRights = requesterRights;
        this.changeControlClient = changeControlClient;
        this.approvals = approvals;
        this.payloads = payloads;
        this.clock = clock;
    }

    /**
     * @param needsApproval of {@link org.eclipse.slm.resource_management.common.jobguard.ResourceJobGuard}
     * @param subject       shown to the approvers, only asked if the job needs approval
     * @param payload       see {@link #gate(ResourceOperation, Object, JwtAuthenticationToken)}
     * @return the job that waits for approval or a production window, or empty if the caller shall start it now
     */
    public Optional<GatedResourceJob> gate(ResourceOperation operation, boolean needsApproval,
                                           Supplier<JobSubject> subject, Object payload, JwtAuthenticationToken jwt) {
        return needsApproval ? Optional.of(this.awaitApproval(operation, subject.get(), payload, jwt))
                : this.gate(operation, payload, jwt);
    }

    /**
     * @param payload what the {@link GatedResourceJobHandler} needs to start the job later, stored as JSON in Vault
     * @return the waiting job, or empty if the caller shall start the job now
     * @throws ResponseStatusException 409 if a job already waits for one of the resources
     */
    public Optional<GatedResourceJob> gate(ResourceOperation operation, Object payload, JwtAuthenticationToken jwt) {
        this.checkNoneWaits(operation.resourceIds());
        var states = operation.resourceIds().stream().map(this.productionWindows::stateOf)
                .filter(ProductionWindowState::hasWindow).toList();
        if (states.stream().allMatch(ProductionWindowState::open)) {
            return Optional.empty();
        }
        var now = this.clock.instant();
        var job = this.newJob(operation, payload, jwt, now);
        waitFor(job, states, now);
        var saved = this.store(job);
        LOG.info("{} on {} waits for the production window as gated job [id='{}']: {}", operation.kind(),
                operation.resourceIds(), saved.getId(), saved.getLastEvaluation());
        return Optional.of(saved);
    }

    private GatedResourceJob newJob(ResourceOperation operation, Object payload, JwtAuthenticationToken jwt,
                                    Instant now) {
        var user = UserContext.fromJwt(jwt);
        var job = new GatedResourceJob();
        job.setKind(operation.kind());
        job.setResourceIds(operation.resourceIds());
        job.setPayload(this.objectMapper.writeValueAsString(payload));
        job.setRequestedBy(user.getUserId());
        job.setAccessChecked(this.requesterRights.accessible(operation.resourceIds(), user, AccessMode.WRITE));
        job.setCreated(Date.from(now));
        return job;
    }

    /** Stores a new job, its payload only in Vault. Without Vault nothing is stored. */
    private GatedResourceJob store(GatedResourceJob job) {
        var ref = UUID.randomUUID();
        try {
            this.payloads.write(ref, job.getPayload());
        } catch (RuntimeException e) {
            LOG.warn("{} on {} not stored, its parameters could not be written to Vault ({})", job.getKind(),
                    job.getResourceIds(), e.getClass().getSimpleName());
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "The parameters of the job could not be stored in Vault, try again later");
        }
        job.setPayloadRef(ref);
        try {
            return this.repository.save(job);
        } catch (RuntimeException e) {
            try {
                this.payloads.delete(ref);
            } catch (RuntimeException deleteFailure) {
                LOG.warn("Parameters [ref='{}'] of a job that was not stored remain in Vault ({})", ref,
                        deleteFailure.getClass().getSimpleName());
            }
            throw e;
        }
    }

    private static void waitFor(GatedResourceJob job, List<ProductionWindowState> states, Instant now) {
        var windows = new HashMap<UUID, UUID>();
        states.forEach(state -> windows.put(state.resourceId(), state.profileId()));
        job.setWindows(windows);
        job.setDeadline(Date.from(now.plus(states.stream().map(ProductionWindowState::timeoutMinutes)
                .min(Integer::compare).map(Duration::ofMinutes).orElse(START_TIMEOUT))));
        evaluated(job, states, now);
    }

    /**
     * Stores a job on resources under change control; it starts only after a change request for {@link #targetRefOf}
     * was approved. Several jobs may await approval for the same resource.
     *
     * @param payload see {@link #gate}
     */
    public GatedResourceJob awaitApproval(ResourceOperation operation, JobSubject subject, Object payload,
                                          JwtAuthenticationToken jwt) {
        var now = this.clock.instant();
        var job = this.newJob(operation, payload, jwt, now);
        job.setState(GatedResourceJobState.AWAITING_APPROVAL);
        job.setSubject(subject.name());
        job.setSubjectId(subject.id());
        job.setFromVersion(subject.fromVersion());
        job.setToVersion(subject.toVersion());
        job.setContentHash(hashOf(job));
        job.setDeadline(Date.from(now.plus(APPROVAL_TIMEOUT)));
        job.setLastEvaluation("Waits for the approval of a change request");
        var saved = this.store(job);
        LOG.info("{} on {} waits for approval as gated job [id='{}']", operation.kind(), operation.resourceIds(),
                saved.getId());
        return saved;
    }

    /** What a change request for the job has as target. */
    public static String targetRefOf(GatedResourceJob job) {
        return ResourceChangePlan.targetRefOf(PLAN_TYPE, String.valueOf(job.getId()));
    }

    /**
     * Fixed once, because a stored job never changes. Salted: the payload can contain passwords, which must not be
     * guessable from the hash.
     */
    private static String hashOf(GatedResourceJob job) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            for (var part : new String[] {UUID.randomUUID().toString(), job.getKind().name(),
                    job.getResourceIds().toString(), job.getPayload(), job.getRequestedBy()}) {
                var bytes = part.getBytes(StandardCharsets.UTF_8);
                digest.update((bytes.length + ":").getBytes(StandardCharsets.UTF_8));
                digest.update(bytes);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * The change request of the job was rejected, withdrawn or failed: a job that has not started is cancelled. Nothing
     * happens if it ended, is starting, or belongs to another change request.
     */
    public void disapproved(GatedResourceJob job, UUID changeRequestId, String reason) {
        var waits = job.getState() == GatedResourceJobState.AWAITING_APPROVAL
                || (job.getState() == GatedResourceJobState.WAITING
                        && Objects.equals(job.getChangeRequestId(), changeRequestId));
        if (!waits) {
            return;
        }
        job.setChangeRequestId(changeRequestId);
        try {
            this.finish(job, GatedResourceJobState.CANCELLED, reason);
        } catch (OptimisticLockingFailureException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Gated job '" + job.getId() + "' changed meanwhile");
        }
    }

    /**
     * The change request of the job was approved: from now on it waits for its production windows like any other job.
     * {@link GatedResourceJobRunner} asks the service management for the approval itself right before the start, so
     * this call alone starts nothing. Repeating it for the same change request changes nothing. An emergency change
     * request replaces the jobs that wait for a production window of the same resources.
     *
     * @throws ResponseStatusException 409 if the job does not await approval, or another job waits for a resource
     */
    public GatedResourceJob approved(GatedResourceJob job, UUID changeRequestId) {
        Objects.requireNonNull(changeRequestId, "changeRequestId");
        if (changeRequestId.equals(job.getChangeRequestId())) {
            return job;
        }
        if (job.getState() != GatedResourceJobState.AWAITING_APPROVAL) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Gated job '" + job.getId() + "' is "
                    + job.getState() + " and does not await approval");
        }
        if (this.waitingFor(job.getResourceIds()).isPresent() && this.isEmergency(job, changeRequestId)) {
            this.replaceWaiting(job.getResourceIds(), changeRequestId);
        }
        this.checkNoneWaits(job.getResourceIds());
        var states = job.getResourceIds().stream().map(this.productionWindows::stateOf)
                .filter(ProductionWindowState::hasWindow).toList();
        job.setChangeRequestId(changeRequestId);
        job.setState(GatedResourceJobState.WAITING);
        waitFor(job, states, this.clock.instant());
        // evaluated again by the runner, which also knows about emergencies
        job.setLastEvaluatedAt(null);
        try {
            return this.repository.saveAndFlush(job);
        } catch (OptimisticLockingFailureException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Gated job '" + job.getId() + "' changed meanwhile");
        }
    }

    /**
     * Whether a job without a request may start now, e.g. of a scheduler that works off the plan of a user. The token of
     * the user no longer exists, so everything a request checks before {@link #gate(ResourceOperation, Object,
     * JwtAuthenticationToken)} is checked here with the current rights of the user: role, write access to every
     * resource and change control; then the production windows. Nothing is stored: a caller that may not start yet
     * keeps the job itself and asks again, right before every start.
     *
     * @param requesterId Keycloak user id of the user the job runs for
     * @throws RequesterRights.RequesterRightsLostException if the user was deleted or misses the role or an access
     * @throws ResourceUnderChangeControlException          if a resource is under change control: the job needs a
     *                                                      change request, see the other {@code decide}
     * @throws JobCheckUnavailableException                 if a check could not be made: do not start, ask again later
     */
    public JobStartDecision decide(ResourceOperation operation, String requesterId) {
        if (operation.resourceIds().isEmpty()) {
            throw new IllegalArgumentException("A job without resources cannot be checked");
        }
        available("rights of the requester",
                () -> this.requesterRights.check(requesterId, operation.resourceIds()));
        var underChangeControl = this.underChangeControl(operation.resourceIds());
        if (!underChangeControl.isEmpty()) {
            throw new ResourceUnderChangeControlException("Resources " + underChangeControl + " are under change control: "
                    + operation.kind() + " needs a change request");
        }
        return this.startOf(operation, false).orElseGet(JobStartDecision.StartNow::new);
    }

    /**
     * Like {@link #decide(ResourceOperation, String)} for a job of an approved plan: instead of the change control
     * setting, the change request has to be approved, being executed and for exactly this plan, and the plan has to
     * contain the job. An emergency change request skips the production windows and replaces the jobs that wait for them on
     * the same resources. The approval is not used up: every
     * step of the plan asks again.
     *
     * @param subjectId {@link ResourceChangePlan.Item#subjectId} of the resources in the plan
     * @param plan      as it is now, with the user it runs for
     * @throws ChangeNotApprovedException if the change request does not permit the job (any more)
     */
    public JobStartDecision decide(ResourceOperation operation, String subjectId, ResourceChangePlan plan,
                                   UUID changeRequestId) {
        if (operation.resourceIds().isEmpty()) {
            throw new IllegalArgumentException("A job without resources cannot be checked");
        }
        Objects.requireNonNull(changeRequestId, "changeRequestId");
        var contained = operation.kind() == plan.kind() && operation.resourceIds().stream().allMatch(resourceId ->
                plan.items().stream().anyMatch(item -> resourceId.equals(item.resourceId())
                        && Objects.equals(subjectId, item.subjectId())));
        if (!contained) {
            throw new ChangeNotApprovedException("The plan of change request '" + changeRequestId
                    + "' does not contain this job");
        }
        var approval = available("approval of the change request", () -> this.approvals.approvalOf(changeRequestId,
                ResourceChangePlan.targetRefOf(plan.type(), plan.id()), plan.contentHash()));
        if (approval == ResourceChangeApprovals.Approval.NONE) {
            throw new ChangeNotApprovedException("Change request '" + changeRequestId
                    + "' does not permit the job (any more)");
        }
        available("rights of the requester",
                () -> this.requesterRights.checkApproved(plan.requesterId(), operation.resourceIds()));
        var emergency = approval == ResourceChangeApprovals.Approval.EXECUTING_EMERGENCY;
        if (emergency) {
            this.replaceWaiting(operation.resourceIds(), changeRequestId);
        }
        return this.startOf(operation, emergency)
                .orElseGet(JobStartDecision.StartNow::new);
    }

    /** What the job has to wait for, empty if nothing. */
    private Optional<JobStartDecision> startOf(ResourceOperation operation, boolean emergency) {
        var waiting = this.waitingFor(operation.resourceIds());
        if (waiting.isPresent()) {
            return Optional.of(new JobStartDecision.OtherJobWaits(waiting.get().getId(), waiting.get().getKind()));
        }
        if (emergency) {
            return Optional.empty();
        }
        var closed = available("production window", () -> operation.resourceIds().stream()
                .map(this.productionWindows::stateOf).toList()).stream()
                .filter(state -> state.hasWindow() && !state.open()).toList();
        return closed.isEmpty() ? Optional.empty() : Optional.of(new JobStartDecision.WindowClosed(detailOf(closed),
                nextStartOf(closed), pollIntervalOf(closed)));
    }

    /**
     * Those of the resources that are under change control: a change of them needs a change request.
     *
     * @throws JobCheckUnavailableException if the service management cannot be asked
     */
    public Set<UUID> underChangeControl(Collection<UUID> resourceIds) {
        return available("change control", () -> this.changeControlClient.underChangeControl(resourceIds));
    }

    private static <T> T available(String check, Supplier<T> call) {
        try {
            return call.get();
        } catch (RequesterRights.RequesterRightsLostException e) {
            throw e;
        } catch (RuntimeException e) {
            // Class name only and no cause: messages of client exceptions may contain tokens
            throw new JobCheckUnavailableException("The " + check + " could not be checked ("
                    + e.getClass().getSimpleName() + ")");
        }
    }

    private boolean isEmergency(GatedResourceJob job, UUID changeRequestId) {
        try {
            return this.approvals.approvalOf(changeRequestId, targetRefOf(job), job.getContentHash())
                    == ResourceChangeApprovals.Approval.EXECUTING_EMERGENCY;
        } catch (RuntimeException e) {
            // Class name only and no cause: messages of client exceptions may contain tokens
            LOG.warn("Cannot ask whether change request [id='{}'] is an emergency ({}), waiting jobs are kept",
                    changeRequestId, e.getClass().getSimpleName());
            return false;
        }
    }

    /** Cancels the jobs that wait for a production window; one that is starting already is left alone. */
    private void replaceWaiting(Collection<UUID> resourceIds, UUID emergencyChangeRequestId) {
        for (var other : this.repository.findByState(GatedResourceJobState.WAITING)) {
            if (Collections.disjoint(other.getResourceIds(), resourceIds)
                    || emergencyChangeRequestId.equals(other.getChangeRequestId())) {
                continue;
            }
            try {
                this.finish(other, GatedResourceJobState.CANCELLED, "Replaced by emergency change request '"
                        + emergencyChangeRequestId + "'");
            } catch (OptimisticLockingFailureException e) {
                LOG.info("Gated job [id='{}'] is starting or changed meanwhile, not replaced", other.getId());
            }
        }
    }

    private void checkNoneWaits(Collection<UUID> resourceIds) {
        this.waitingFor(resourceIds).ifPresent(other -> {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A " + other.getKind()
                    + " waits for the production window of the same resource (gated job '" + other.getId()
                    + "'); cancel it first");
        });
    }

    private Optional<GatedResourceJob> waitingFor(Collection<UUID> resourceIds) {
        return Stream.of(GatedResourceJobState.WAITING, GatedResourceJobState.STARTING)
                .flatMap(state -> this.repository.findByState(state).stream())
                .filter(other -> !Collections.disjoint(other.getResourceIds(), resourceIds))
                .findFirst();
    }

    /** Records the result of an evaluation; the windows count as open only if all are. */
    static void evaluated(GatedResourceJob job, List<ProductionWindowState> states, Instant now) {
        var closed = states.stream().filter(state -> !state.open()).toList();
        job.setLastEvaluatedAt(Date.from(now));
        job.setPollIntervalSeconds(pollIntervalOf(states));
        job.setLastEvaluation(shorten(closed.isEmpty() ? "open" : detailOf(closed)));
        var next = nextStartOf(closed);
        job.setNextWindowStart(next == null ? null : Date.from(next));
    }

    private static String detailOf(List<ProductionWindowState> closed) {
        return closed.stream().map(state -> state.resourceId() + ": " + state.detail()).collect(Collectors.joining("; "));
    }

    /** When the closed windows open next, null if not known for all of them. */
    private static Instant nextStartOf(List<ProductionWindowState> closed) {
        var starts = closed.stream().map(ProductionWindowState::nextWindowStart).toList();
        return starts.isEmpty() || starts.stream().anyMatch(Objects::isNull) ? null : Collections.max(starts);
    }

    private static int pollIntervalOf(List<ProductionWindowState> states) {
        return states.stream().map(ProductionWindowState::pollIntervalSeconds).min(Integer::compare).orElse(0);
    }

    /** The payload of a job from Vault, empty if it does not exist (any more); throws if Vault cannot be asked. */
    Optional<String> readPayload(GatedResourceJob job) {
        return job.getPayloadRef() == null ? Optional.empty() : this.payloads.read(job.getPayloadRef());
    }

    /**
     * Deletes the payload of an ended job. If that fails, the job keeps its reference and
     * {@link GatedResourceJobRunner} tries again.
     */
    GatedResourceJob deletePayload(GatedResourceJob job) {
        if (job.getPayloadRef() == null) {
            return job;
        }
        try {
            this.payloads.delete(job.getPayloadRef());
            job.setPayloadRef(null);
            return this.repository.saveAndFlush(job);
        } catch (RuntimeException e) {
            LOG.warn("Parameters of gated job [id='{}'] not deleted, trying again later ({})", job.getId(),
                    e.getClass().getSimpleName());
            return job;
        }
    }

    /** Reads the payload given to {@link #gate}, for the {@link GatedResourceJobHandler}. */
    public <T> T payloadOf(GatedResourceJob job, Class<T> type) {
        return this.objectMapper.readValue(job.getPayload(), type);
    }

    /** Cancels a waiting job; 409 if it does not wait (anymore). */
    public GatedResourceJob cancel(GatedResourceJob job, String cancelledBy) {
        if (job.getState() != GatedResourceJobState.WAITING
                && job.getState() != GatedResourceJobState.AWAITING_APPROVAL) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Gated job '" + job.getId() + "' is "
                    + job.getState() + ", only waiting jobs can be cancelled");
        }
        job.setCancelledBy(cancelledBy);
        try {
            return this.finish(job, GatedResourceJobState.CANCELLED, null);
        } catch (OptimisticLockingFailureException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Gated job '" + job.getId()
                    + "' is starting or changed meanwhile, only waiting jobs can be cancelled");
        }
    }

    GatedResourceJob finish(GatedResourceJob job, GatedResourceJobState state, String failure) {
        job.setState(state);
        job.setFinishedAt(Date.from(this.clock.instant()));
        job.setFailure(shorten(failure));
        LOG.info("Gated job [id='{}'] {} {}", job.getId(), state, failure == null ? "" : failure);
        // the parameters may contain passwords and are not needed any more
        var saved = this.deletePayload(this.repository.saveAndFlush(job));
        this.notifications.finished(saved);
        return saved;
    }

    private static String shorten(String text) {
        return text == null || text.length() <= 2000 ? text : text.substring(0, 1997) + "...";
    }
}
