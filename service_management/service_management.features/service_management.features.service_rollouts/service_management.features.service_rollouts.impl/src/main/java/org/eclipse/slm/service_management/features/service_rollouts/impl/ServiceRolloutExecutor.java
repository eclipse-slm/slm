package org.eclipse.slm.service_management.features.service_rollouts.impl;

import org.eclipse.slm.service_management.features.change_requests.api.guard.ChangeRequestExecutionScope;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ChangeRequestCompletion;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ChangeRequestExecutions;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceJobRun;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrder;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrderResult;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedJobState;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedServiceJob;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstance;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstanceNotFoundException;
import org.eclipse.slm.service_management.features.service_deployment.api.update.UpdateJobRun;
import org.eclipse.slm.service_management.features.service_deployment.impl.deployment.ServiceOrderJpaRepository;
import org.eclipse.slm.service_management.features.service_deployment.impl.jobs.ServiceJobRegistry;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancesHandler;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceOffering;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersion;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferings.ServiceOfferingHandler;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRollout;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutMode;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutState;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutTarget;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutTargetState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Runs the approved rollouts in the background. Each tick ({@code service-management.rollouts.executor-interval-ms})
 * handles every active rollout (and cancelled ones with running targets); rollouts waiting for the approval of their
 * change request ({@code PENDING_APPROVAL}) are not touched:
 * <ol>
 *     <li>{@code PENDING} becomes {@code RUNNING}.</li>
 *     <li>Running targets are synced with their update job: running while the job is registered in the
 *     {@link ServiceJobRegistry}, then the result of its service order decides ({@code SUCCEEDED} / {@code FAILED}).
 *     If neither the job nor the order is found for {@link #LOST_RESULT_TIMEOUT} (job dropped as stale, service
 *     restarted), the target fails. A successful job only counts once its post-deployment verification passed
 *     ({@link ServiceRolloutTargetVerification}); an automatic rollback by the verification fails the target and
 *     pauses the rollout regardless of {@code maxFailures}.</li>
 *     <li>Targets that wait for the production window of their resource ({@code WAITING}, gated job of #277) are
 *     followed through their gated job: started, they run as above with the service order of the job; timed out,
 *     cancelled or failed, the target fails. A waiting target counts towards {@code maxParallel}; the lost-result and
 *     orphan timeouts do not apply while it waits. A paused rollout cancels its waiting jobs (targets pending
 *     again).</li>
 *     <li>Once {@code maxFailures} targets failed (since the last resume) a running rollout pauses.</li>
 *     <li>A running rollout starts pending targets while fewer than {@code maxParallel} run. Starting is claim, start,
 *     link (see {@link #startTarget}), so a started job is always found again (orphan recovery in
 *     {@link #syncTarget}).</li>
 *     <li>A rollout without pending or running targets ends: {@code COMPLETED}, or {@code FAILED} if a target
 *     failed; its change request is completed with the outcome ({@link ChangeRequestCompletion}).</li>
 * </ol>
 *
 * <p>The targets run as the SLM itself (system authentication, role {@code slm-system}), never with a stored user
 * token: the rights of the creator were checked when the rollout was planned and the change request approved. Each
 * update / rollback runs inside the execution of the rollout's change request
 * ({@link ChangeRequestExecutionScope#runAs}), so change control lets it pass for exactly the approved instances, and
 * its service order records the change request id and, as {@code onBehalfOf}, the person on whose behalf the change
 * request executes (the approver, as for single updates and rollbacks; the requester if no approval was needed). The
 * creator of the rollout stays visible on the change request. All state is in the database.
 * Optimistic locking conflicts with concurrent REST calls (pause, cancel) end the tick of that rollout; the next tick
 * continues.
 */
@Component
public class ServiceRolloutExecutor {

    private static final Logger LOG = LoggerFactory.getLogger(ServiceRolloutExecutor.class);

    /** A running target whose job and order are both gone for this long failed (no result will arrive). */
    static final Duration LOST_RESULT_TIMEOUT = Duration.ofMinutes(2);

    /** A claimed target without linked job is put back to pending after this time if no job is found for it. */
    static final Duration ORPHAN_CLAIM_TIMEOUT = Duration.ofMinutes(2);

    /** Clock tolerance when matching service orders created for a claim. */
    static final Duration CLOCK_TOLERANCE = Duration.ofSeconds(5);

    static final String MESSAGE_NOT_FOUND = "Service instance not found";
    static final String MESSAGE_NO_SYSTEM_IDENTITY = "No system identity is configured to run rollouts";
    static final String MESSAGE_NOT_EXECUTING = "The change request of the rollout is not executing, the rollout "
            + "cannot start further targets";
    static final String MESSAGE_CHANGED_SINCE_APPROVAL = "The service instance changed since the rollout was "
            + "approved (version now '%s', approved from '%s' to '%s'), not changed";
    static final String MESSAGE_CANCELLED = "Cancelled";
    static final String MESSAGE_NOT_APPROVED = "Not changed: the change request of the rollout was not executed";
    static final String MESSAGE_CHANGE_REQUEST_ENDED = "Not changed: the change request of the rollout failed before "
            + "this service instance was started";
    static final String MESSAGE_VERIFICATION_PENDING = "Job succeeded, waiting for the post-deployment verification";
    static final String MESSAGE_WAITING = "Waiting for the production window of the resource";
    static final String MESSAGE_GATED_JOB_NOT_FOUND = "The job waiting for the production window no longer exists";
    static final String MESSAGE_RESULT_LOST = "No result of the job received (dropped as stale or the service "
            + "management restarted)";

    private final ServiceRolloutJpaRepository serviceRolloutJpaRepository;

    private final ServiceRolloutPlanner serviceRolloutPlanner;

    private final ServiceInstancesHandler serviceInstancesHandler;

    private final ServiceOfferingHandler serviceOfferingHandler;

    private final ServiceJobRegistry serviceJobRegistry;

    private final ServiceOrderJpaRepository serviceOrderJpaRepository;

    private final ServiceRolloutTargetVerification targetVerification;

    private final ChangeRequestExecutions changeRequestExecutions;

    private final ChangeRequestCompletion changeRequestCompletion;

    private final ServiceRolloutGates gates;

    /** Identity of the SLM (role slm-system) the targets run with; null if not configured. */
    private Supplier<JwtAuthenticationToken> systemAuthentication;

    private final Clock clock;

    @Autowired
    public ServiceRolloutExecutor(ServiceRolloutJpaRepository serviceRolloutJpaRepository,
                                  ServiceRolloutPlanner serviceRolloutPlanner,
                                  ServiceInstancesHandler serviceInstancesHandler,
                                  ServiceOfferingHandler serviceOfferingHandler,
                                  ServiceJobRegistry serviceJobRegistry,
                                  ServiceOrderJpaRepository serviceOrderJpaRepository,
                                  ObjectProvider<ServiceRolloutTargetVerification> targetVerification,
                                  ChangeRequestExecutions changeRequestExecutions,
                                  ChangeRequestCompletion changeRequestCompletion,
                                  ServiceRolloutGates gates) {
        this(serviceRolloutJpaRepository, serviceRolloutPlanner, serviceInstancesHandler, serviceOfferingHandler,
                serviceJobRegistry, serviceOrderJpaRepository,
                targetVerification.getIfAvailable(() -> ServiceRolloutTargetVerification.NONE),
                changeRequestExecutions, changeRequestCompletion, gates, null, Clock.systemUTC());
    }

    ServiceRolloutExecutor(ServiceRolloutJpaRepository serviceRolloutJpaRepository,
                           ServiceRolloutPlanner serviceRolloutPlanner,
                           ServiceInstancesHandler serviceInstancesHandler,
                           ServiceOfferingHandler serviceOfferingHandler,
                           ServiceJobRegistry serviceJobRegistry,
                           ServiceOrderJpaRepository serviceOrderJpaRepository,
                           ServiceRolloutTargetVerification targetVerification,
                           ChangeRequestExecutions changeRequestExecutions,
                           ChangeRequestCompletion changeRequestCompletion,
                           ServiceRolloutGates gates,
                           Supplier<JwtAuthenticationToken> systemAuthentication,
                           Clock clock) {
        this.serviceRolloutJpaRepository = serviceRolloutJpaRepository;
        this.serviceRolloutPlanner = serviceRolloutPlanner;
        this.serviceInstancesHandler = serviceInstancesHandler;
        this.serviceOfferingHandler = serviceOfferingHandler;
        this.serviceJobRegistry = serviceJobRegistry;
        this.serviceOrderJpaRepository = serviceOrderJpaRepository;
        this.targetVerification = targetVerification;
        this.changeRequestExecutions = changeRequestExecutions;
        this.changeRequestCompletion = changeRequestCompletion;
        this.gates = gates;
        this.systemAuthentication = systemAuthentication;
        this.clock = clock;
    }

    @Autowired(required = false)
    void setSystemAuthentication(@Qualifier("systemAuthenticationSupplier")
                                 Supplier<JwtAuthenticationToken> systemAuthentication) {
        this.systemAuthentication = systemAuthentication;
    }

    @Scheduled(fixedDelayString = "${service-management.rollouts.executor-interval-ms:10000}",
            initialDelayString = "${service-management.rollouts.executor-interval-ms:10000}")
    public void tick() {
        var rollouts = new ArrayList<>(this.serviceRolloutJpaRepository.findByStateIn(
                List.of(ServiceRolloutState.PENDING, ServiceRolloutState.RUNNING, ServiceRolloutState.PAUSED)));
        for (var open : List.of(ServiceRolloutTargetState.RUNNING, ServiceRolloutTargetState.WAITING)) {
            this.serviceRolloutJpaRepository.findByStateWithTargetInState(ServiceRolloutState.CANCELLED, open).stream()
                    .filter(r -> rollouts.stream().noneMatch(known -> known.getId().equals(r.getId())))
                    .forEach(rollouts::add);
        }
        rollouts.sort(Comparator.comparing(ServiceRollout::getCreated));
        for (var rollout : rollouts) {
            try {
                this.process(rollout);
            } catch (OptimisticLockingFailureException e) {
                LOG.debug("Rollout [id='{}'] changed concurrently, continuing on the next tick", rollout.getId());
            } catch (RuntimeException e) {
                LOG.error("Processing rollout [id='{}'] failed ({})", rollout.getId(), e.getClass().getSimpleName());
            }
        }
    }

    void process(ServiceRollout rollout) {
        if (rollout.getState() == ServiceRolloutState.PENDING) {
            rollout.setState(ServiceRolloutState.RUNNING);
            rollout.setStarted(this.now());
            LOG.info("Rollout [id='{}'] of service offering [id='{}'] started", rollout.getId(),
                    rollout.getServiceOfferingId());
        }

        for (var target : rollout.getTargets()) {
            if (target.getState() == ServiceRolloutTargetState.WAITING) {
                this.syncWaitingTarget(rollout, target);
            }
            if (target.getState() == ServiceRolloutTargetState.RUNNING) {
                this.syncTarget(rollout, target);
            }
        }
        this.pauseOnFailures(rollout);
        if (rollout.getState() == ServiceRolloutState.PAUSED) {
            this.releaseWaitingTargets(rollout);
        }
        rollout = this.save(rollout);

        if (rollout.getState() == ServiceRolloutState.RUNNING) {
            rollout = this.startPendingTargets(rollout);
        }

        if (this.complete(rollout)) {
            rollout = this.save(rollout);
            reportEnd(this.changeRequestCompletion, rollout);
        }
    }

    // ---- Sync ------------------------------------------------------------------------------------------------------

    /** Updates a running target from its job (registry) and service order. */
    void syncTarget(ServiceRollout rollout, ServiceRolloutTarget target) {
        var now = this.clock.instant();
        var run = this.findUpdateJobRun(target.getServiceInstanceId());

        if (target.getServiceOrderId() == null) {
            // Orphan claim: started (maybe) but the job was not linked (crash or conflict between start and link)
            if (run.isPresent() && run.get().getServiceOrder().getServiceOfferingVersionId() != null
                    && run.get().getServiceOrder().getServiceOfferingVersionId()
                            .equals(target.getToServiceOfferingVersionId())) {
                this.link(target, run.get());
                return;
            }
            var order = this.findOrderOfClaim(target);
            var waiting = order.isPresent() ? Optional.<GatedServiceJob>empty()
                    : this.gates.waitingJobOf(target.getServiceInstanceId(), rollout.getChangeRequestId());
            if (order.isPresent()) {
                target.setServiceOrderId(order.get().getId());
            } else if (waiting.isPresent()) {
                // the job waits for the production window, but the target was not saved as waiting (e.g. restart)
                this.waitFor(target, waiting.get());
                return;
            } else {
                if (target.getStartedAt() == null
                        || target.getStartedAt().toInstant().plus(ORPHAN_CLAIM_TIMEOUT).isBefore(now)) {
                    LOG.warn("Rollout [id='{}']: no job found for the claim of service instance [id='{}'], target "
                            + "is pending again", rollout.getId(), target.getServiceInstanceId());
                    target.setStartedAt(null);
                    target.setLastSeenRunningAt(null);
                    target.setState(ServiceRolloutTargetState.PENDING);
                    if (rollout.getState() == ServiceRolloutState.CANCELLED) {
                        this.finish(target, ServiceRolloutTargetState.SKIPPED, MESSAGE_CANCELLED);
                    }
                }
                return;
            }
        }

        if (run.isPresent() && target.getServiceOrderId().equals(run.get().getServiceOrder().getId())) {
            target.setLastSeenRunningAt(Date.from(now));
            if (run.get().getAnsibleJobId() != null) {
                target.setAnsibleJobId(run.get().getAnsibleJobId());
            }
            return;
        }

        var order = this.serviceOrderJpaRepository.findById(target.getServiceOrderId());
        if (order.isPresent() && order.get().getServiceOrderResult() != null) {
            if (order.get().getAnsibleJobId() != null) {
                target.setAnsibleJobId(order.get().getAnsibleJobId());
            }
            if (order.get().getServiceOrderResult() == ServiceOrderResult.SUCCESSFULL) {
                if (!this.applyVerification(rollout, target, now)) {
                    return; // verification still running
                }
            } else {
                this.finish(target, ServiceRolloutTargetState.FAILED, "The job of the "
                        + (rollout.getMode() == ServiceRolloutMode.UPDATE_TO_VERSION ? "update" : "rollback")
                        + " failed" + (target.getAnsibleJobId() == null ? "" : " (job '" + target.getAnsibleJobId() + "')"));
            }
            LOG.info("Rollout [id='{}']: service instance [id='{}'] {}", rollout.getId(),
                    target.getServiceInstanceId(), target.getState());
            return;
        }

        // Neither running nor finished: the result is written right after the job left the registry, so wait a bit
        var lastSeen = target.getLastSeenRunningAt() != null ? target.getLastSeenRunningAt() : target.getStartedAt();
        if (lastSeen == null || lastSeen.toInstant().plus(LOST_RESULT_TIMEOUT).isBefore(now)) {
            this.finish(target, ServiceRolloutTargetState.FAILED, MESSAGE_RESULT_LOST);
        }
    }

    /**
     * Follows a target that waits for the production window through its gated job: still waiting (or being started),
     * it stays; started, it runs with the service order of the job; timed out, cancelled or failed, the target fails,
     * unless the rollout was cancelled or its change request no longer executes (then the target is skipped: the job
     * ended because of that, e.g. its start was refused). A cancelled rollout cancels the jobs that still wait.
     */
    void syncWaitingTarget(ServiceRollout rollout, ServiceRolloutTarget target) {
        var cancelled = rollout.getState() == ServiceRolloutState.CANCELLED;
        if (cancelled && this.gates.cancel(target.getGatedJobId(), rollout)) {
            this.finish(target, ServiceRolloutTargetState.SKIPPED, MESSAGE_CANCELLED);
            return;
        }
        var job = this.gates.find(target.getGatedJobId());
        if (job.isEmpty()) {
            this.finish(target, ServiceRolloutTargetState.FAILED, MESSAGE_GATED_JOB_NOT_FOUND);
            return;
        }
        var state = job.get().getState();
        switch (state) {
            case WAITING, STARTING -> target.setMessage(waitingMessage(job.get()));
            case STARTED -> {
                var now = this.now();
                target.setState(ServiceRolloutTargetState.RUNNING);
                target.setServiceOrderId(job.get().getServiceOrderId());
                target.setStartedAt(now);
                target.setLastSeenRunningAt(now);
                target.setMessage(null);
                LOG.info("Rollout [id='{}']: production window of service instance [id='{}'] opened, job started",
                        rollout.getId(), target.getServiceInstanceId());
            }
            case TIMED_OUT, CANCELLED, FAILED -> {
                if (ServiceRolloutGates.isCancelledBy(job.get(), rollout) && !cancelled) {
                    // cancelled by the rollout itself (pause; the save of the target failed afterwards): not
                    // started, so the target is pending again
                    this.backToPending(target);
                    return;
                }
                if (cancelled) {
                    // the rollout ended first (e.g. its change request was stopped and the start then refused):
                    // not a failure of the target
                    this.finish(target, ServiceRolloutTargetState.SKIPPED, MESSAGE_CANCELLED);
                    return;
                }
                if (rollout.getChangeRequestId() != null
                        && this.changeRequestExecutions.executionOf(rollout.getChangeRequestId()).isEmpty()) {
                    // the change request no longer executes (kill switch, expired approval): the rollout pauses
                    // or ends because of that, the target is not counted as failed
                    this.finish(target, ServiceRolloutTargetState.SKIPPED, MESSAGE_CHANGE_REQUEST_ENDED);
                    return;
                }
                var detail = job.get().getFailure() != null ? job.get().getFailure()
                        : job.get().getCancelledBy() != null ? "by " + job.get().getCancelledBy()
                        : job.get().getLastEvaluation();
                this.finish(target, ServiceRolloutTargetState.FAILED, "Not started, the job waiting for the "
                        + "production window ended " + state + (detail == null ? "" : ": " + detail));
                LOG.info("Rollout [id='{}']: service instance [id='{}'] {}", rollout.getId(),
                        target.getServiceInstanceId(), target.getMessage());
            }
        }
    }

    /**
     * A paused rollout does not hold slots of production windows: its waiting jobs are cancelled and their targets are
     * pending again, so a resume starts them on the normal path (with a fresh check of the change request). Jobs that
     * are already being started are followed.
     */
    private void releaseWaitingTargets(ServiceRollout rollout) {
        for (var target : rollout.getTargets()) {
            if (target.getState() == ServiceRolloutTargetState.WAITING
                    && this.gates.cancel(target.getGatedJobId(), rollout)) {
                LOG.info("Rollout [id='{}'] paused: waiting job of service instance [id='{}'] cancelled, target is "
                        + "pending again", rollout.getId(), target.getServiceInstanceId());
                this.backToPending(target);
            }
        }
    }

    private void backToPending(ServiceRolloutTarget target) {
        target.setState(ServiceRolloutTargetState.PENDING);
        target.setGatedJobId(null);
        target.setStartedAt(null);
        target.setLastSeenRunningAt(null);
        target.setMessage(null);
    }

    /** The target waits in {@code job} for the production window (counts towards maxParallel, no timeouts). */
    private void waitFor(ServiceRolloutTarget target, GatedServiceJob job) {
        target.setState(ServiceRolloutTargetState.WAITING);
        target.setGatedJobId(job.getId());
        target.setServiceOrderId(null);
        target.setMessage(waitingMessage(job));
    }

    private static String waitingMessage(GatedServiceJob job) {
        return truncate(MESSAGE_WAITING + (job.getNextWindowStart() == null ? ""
                : ", next window from " + job.getNextWindowStart().toInstant())
                + (job.getLastEvaluation() == null ? "" : " (" + job.getLastEvaluation() + ")"));
    }

    /**
     * Finishes a target whose job succeeded according to its post-deployment verification; false while the
     * verification is still running (the target stays running).
     */
    private boolean applyVerification(ServiceRollout rollout, ServiceRolloutTarget target, java.time.Instant now) {
        var verification = this.targetVerification.verificationOf(target.getServiceOrderId());
        var outcome = verification == null ? ServiceRolloutTargetVerification.Outcome.NONE : verification.outcome();
        var detail = verification == null || verification.message() == null ? "" : ": " + verification.message();
        switch (outcome) {
            case NONE, PASSED -> this.finish(target, ServiceRolloutTargetState.SUCCEEDED, null);
            case PENDING -> {
                target.setLastSeenRunningAt(Date.from(now));
                target.setMessage(MESSAGE_VERIFICATION_PENDING);
                return false;
            }
            case FAILED -> this.finish(target, ServiceRolloutTargetState.FAILED,
                    "Post-deployment verification did not pass" + detail);
            case ROLLED_BACK -> {
                this.finish(target, ServiceRolloutTargetState.FAILED,
                        "Post-deployment verification failed, the service instance was rolled back" + detail);
                if (rollout.getState() == ServiceRolloutState.RUNNING) {
                    rollout.pause("Paused: service instance '" + target.getServiceInstanceId() + "' was rolled back "
                            + "automatically after its post-deployment check", this.now());
                    LOG.info("Rollout [id='{}'] paused: {}", rollout.getId(), rollout.getStateMessage());
                }
            }
        }
        return true;
    }

    /** The newest service order of the instance created for the claim of {@code target}. */
    private Optional<ServiceOrder> findOrderOfClaim(ServiceRolloutTarget target) {
        if (target.getStartedAt() == null) {
            return Optional.empty();
        }
        var notBefore = target.getStartedAt().toInstant().minus(CLOCK_TOLERANCE);
        return this.serviceOrderJpaRepository.findByServiceInstanceId(target.getServiceInstanceId()).stream()
                .filter(o -> o.getCreated() != null && !o.getCreated().toInstant().isBefore(notBefore))
                .filter(o -> target.getToServiceOfferingVersionId() != null
                        && target.getToServiceOfferingVersionId().equals(o.getServiceOfferingVersionId()))
                .max(Comparator.comparing(ServiceOrder::getCreated));
    }

    private void pauseOnFailures(ServiceRollout rollout) {
        if (rollout.getState() != ServiceRolloutState.RUNNING) {
            return;
        }
        var failures = rollout.countTargets(ServiceRolloutTargetState.FAILED) - rollout.getFailureBaseline();
        if (failures >= rollout.getMaxFailures()) {
            rollout.pause("Paused after " + failures + " failed target(s) (maxFailures "
                    + rollout.getMaxFailures() + ")", this.now());
            LOG.info("Rollout [id='{}'] paused: {}", rollout.getId(), rollout.getStateMessage());
        }
    }

    // ---- Start -----------------------------------------------------------------------------------------------------

    private ServiceRollout startPendingTargets(ServiceRollout rollout) {
        var pendingIds = rollout.getTargets().stream()
                .filter(t -> t.getState() == ServiceRolloutTargetState.PENDING)
                .map(ServiceRolloutTarget::getId)
                .toList();
        if (pendingIds.isEmpty()
                || rollout.countStartedTargets() >= rollout.getMaxParallel()) {
            return rollout;
        }
        var execution = rollout.getChangeRequestId() == null ? Optional.<ChangeRequestExecutionScope.Execution>empty()
                : this.changeRequestExecutions.executionOf(rollout.getChangeRequestId());
        if (execution.isEmpty()) {
            // the change request may just have failed (approval expired or revoked): then it ended the rollout
            var current = this.serviceRolloutJpaRepository.findById(rollout.getId()).orElse(rollout);
            if (current.getState() != ServiceRolloutState.RUNNING) {
                return current;
            }
            rollout.pause(MESSAGE_NOT_EXECUTING, this.now());
            LOG.warn("Rollout [id='{}'] paused: change request [id='{}'] is not executing", rollout.getId(),
                    rollout.getChangeRequestId());
            return this.save(rollout);
        }
        if (this.systemAuthentication == null) {
            rollout.pause(MESSAGE_NO_SYSTEM_IDENTITY, this.now());
            LOG.warn("Rollout [id='{}'] paused: {}", rollout.getId(), MESSAGE_NO_SYSTEM_IDENTITY);
            return this.save(rollout);
        }
        JwtAuthenticationToken system;
        try {
            system = this.systemAuthentication.get();
        } catch (RuntimeException e) {
            LOG.warn("Rollout [id='{}']: no system token ({}), retrying on the next tick", rollout.getId(),
                    e.getClass().getSimpleName());
            return rollout;
        }
        for (var targetId : pendingIds) {
            if (rollout.getState() != ServiceRolloutState.RUNNING
                    || rollout.countStartedTargets() >= rollout.getMaxParallel()) {
                break;
            }
            rollout = this.startTarget(rollout, targetId, system, execution.get());
            this.pauseOnFailures(rollout);
            rollout = this.save(rollout);
        }
        return rollout;
    }

    /**
     * Checks a pending target and starts its update / rollback as the SLM itself ({@code system}) inside the execution
     * of the rollout's change request. The access of the creator to the instance was checked when the rollout was
     * planned (with their token) and is part of what was approved; it is not checked again here. Approval is bound to
     * the plan: a target whose instance no longer runs the planned version, or whose version to change to resolves
     * differently now, is skipped. Checks that cannot be evaluated (e.g. offering lookup failed) or another running
     * operation of the instance leave the target pending for the next tick.
     *
     * <p>Claim, start, link: the target is saved as {@code RUNNING} without job before the operation is started, and
     * the job (service order of the update) is linked right after. If the link is lost, {@link #syncTarget} finds the
     * job again.
     */
    ServiceRollout startTarget(ServiceRollout rollout, UUID targetId, JwtAuthenticationToken system,
                               ChangeRequestExecutionScope.Execution execution) {
        var target = rollout.getTarget(targetId);

        ServiceInstance instance;
        try {
            instance = this.serviceInstancesHandler.getServiceInstanceOfUser(target.getServiceInstanceId(), system);
        } catch (ServiceInstanceNotFoundException e) {
            this.finish(target, ServiceRolloutTargetState.FAILED, MESSAGE_NOT_FOUND);
            return rollout;
        }
        if (!rollout.getServiceOfferingId().equals(instance.getServiceOfferingId())) {
            this.finish(target, ServiceRolloutTargetState.FAILED,
                    "Service instance is no longer an instance of the service offering");
            return rollout;
        }
        if (this.findUpdateJobRun(instance.getId()).isPresent()) {
            return rollout; // another update of the instance runs, try again on the next tick
        }

        ServiceOffering offering;
        Optional<ServiceOfferingVersion> to;
        Optional<String> blocked;
        try {
            offering = this.serviceOfferingHandler.getServiceOfferingById(rollout.getServiceOfferingId());
            to = this.serviceRolloutPlanner.resolveTargetVersion(rollout, instance, offering);
            blocked = to.isEmpty() ? Optional.empty()
                    : this.serviceRolloutPlanner.rollbackBlockedReason(rollout, instance, to.get());
        } catch (Exception e) {
            LOG.warn("Rollout [id='{}']: target version of service instance [id='{}'] not resolved ({}), retrying",
                    rollout.getId(), instance.getId(), describe(e));
            return rollout;
        }
        var plannedFrom = target.getFromServiceOfferingVersionId();
        var plannedTo = target.getToServiceOfferingVersionId();
        var currentFrom = instance.getServiceOfferingVersionId();
        if (to.isPresent() && to.get().getId().equals(currentFrom)) {
            this.finish(target, ServiceRolloutTargetState.SKIPPED, ServiceRolloutPlanner.MESSAGE_ALREADY_ON_VERSION);
            return rollout;
        }
        if (to.isEmpty() || (plannedFrom != null && !plannedFrom.equals(currentFrom))
                || (plannedTo != null && !plannedTo.equals(to.get().getId()))) {
            // the approval covers the planned change of this instance only
            this.finish(target, ServiceRolloutTargetState.SKIPPED, String.format(MESSAGE_CHANGED_SINCE_APPROVAL,
                    ServiceRolloutPlanner.versionLabel(offering, currentFrom), target.getFromVersion(),
                    target.getToVersion()));
            return rollout;
        }
        if (blocked.isPresent()) {
            this.finish(target, ServiceRolloutTargetState.SKIPPED,
                    ServiceRolloutPlanner.MESSAGE_ROLLBACK_BLOCKED + blocked.get());
            return rollout;
        }
        target.setToServiceOfferingVersionId(to.get().getId());
        target.setToVersion(to.get().getVersion());

        // Claim
        var now = this.now();
        target.setState(ServiceRolloutTargetState.RUNNING);
        target.setStartedAt(now);
        target.setLastSeenRunningAt(now);
        target.setServiceOrderId(null);
        target.setAnsibleJobId(null);
        rollout = this.save(rollout);
        target = rollout.getTarget(targetId);

        // Start: as the SLM, inside the execution of the change request, on behalf of the approver
        Optional<GatedServiceJob> gated;
        try {
            gated = this.startOperation(rollout, instance.getId(), target.getToServiceOfferingVersionId(), system,
                    execution);
        } catch (ResponseStatusException e) {
            if (e.getStatusCode().value() == HttpStatus.CONFLICT.value()) {
                // another operation of the instance started in the meantime: not a failure, try again later
                target.setState(ServiceRolloutTargetState.PENDING);
                target.setStartedAt(null);
                target.setLastSeenRunningAt(null);
                return rollout;
            }
            this.finish(target, ServiceRolloutTargetState.FAILED, describe(e));
            return rollout;
        } catch (Exception e) {
            this.finish(target, ServiceRolloutTargetState.FAILED, describe(e));
            return rollout;
        }
        if (gated != null && gated.isPresent()) {
            this.waitFor(target, gated.get());
            LOG.info("Rollout [id='{}']: {} of service instance [id='{}'] waits for the production window (gated job "
                    + "[id='{}'])", rollout.getId(), rollout.getMode(), instance.getId(), gated.get().getId());
            return rollout;
        }
        LOG.info("Rollout [id='{}']: {} of service instance [id='{}'] to version '{}' started", rollout.getId(),
                rollout.getMode() == ServiceRolloutMode.UPDATE_TO_VERSION ? "update" : "rollback", instance.getId(),
                target.getToVersion());

        // Link
        var run = this.findUpdateJobRun(instance.getId());
        if (run.isPresent()) {
            this.link(target, run.get());
        }
        return rollout;
    }

    /**
     * Starts the update / rollback of one instance.
     *
     * @return the job that waits for the production window of the instance's resource, or empty if the job started
     */
    private Optional<GatedServiceJob> startOperation(ServiceRollout rollout, UUID serviceInstanceId, UUID toVersionId,
                                JwtAuthenticationToken system, ChangeRequestExecutionScope.Execution execution)
            throws Exception {
        try {
            return ChangeRequestExecutionScope.runAs(execution, () -> {
                try {
                    if (rollout.getMode() == ServiceRolloutMode.UPDATE_TO_VERSION) {
                        return this.serviceInstancesHandler.updateServiceInstanceToVersion(serviceInstanceId,
                                toVersionId, this.reasonOf(rollout), execution.onBehalfOf(),
                                rollout.getChangeRequestId(), system);
                    }
                    return this.serviceInstancesHandler.rollbackServiceInstance(serviceInstanceId, toVersionId,
                            this.reasonOf(rollout), execution.onBehalfOf(), rollout.getChangeRequestId(), system);
                } catch (RuntimeException e) {
                    throw e;
                } catch (Exception e) {
                    throw new CheckedOperationException(e);
                }
            });
        } catch (CheckedOperationException e) {
            throw (Exception) e.getCause();
        }
    }

    /** Carries a checked exception of an operation through {@link ChangeRequestExecutionScope#runAs}. */
    private static final class CheckedOperationException extends RuntimeException {
        CheckedOperationException(Exception cause) {
            super(cause);
        }
    }

    private String reasonOf(ServiceRollout rollout) {
        var prefix = "Rollout " + rollout.getId();
        var reason = rollout.getReason() == null || rollout.getReason().isBlank()
                ? prefix : prefix + ": " + rollout.getReason();
        return truncate(reason);
    }

    private void link(ServiceRolloutTarget target, UpdateJobRun run) {
        target.setServiceOrderId(run.getServiceOrder().getId());
        target.setAnsibleJobId(run.getAnsibleJobId());
        target.setLastSeenRunningAt(this.now());
    }

    private Optional<UpdateJobRun> findUpdateJobRun(UUID serviceInstanceId) {
        return this.serviceJobRegistry
                .find(ServiceJobRun.key(ServiceJobRun.CORRELATION_TYPE_UPDATE, serviceInstanceId.toString()))
                .filter(UpdateJobRun.class::isInstance)
                .map(UpdateJobRun.class::cast);
    }

    // ---- Completion ------------------------------------------------------------------------------------------------

    /** Ends a rollout without open targets; true if it changed. */
    private boolean complete(ServiceRollout rollout) {
        var open = rollout.getTargets().stream().anyMatch(t -> t.getState().isOpen());
        if (open) {
            return false;
        }
        switch (rollout.getState()) {
            case RUNNING, PAUSED -> {
                var failed = rollout.countTargets(ServiceRolloutTargetState.FAILED);
                rollout.setState(failed == 0 ? ServiceRolloutState.COMPLETED : ServiceRolloutState.FAILED);
                if (failed > 0) {
                    rollout.setStateMessage(failed + " target(s) failed");
                }
            }
            case CANCELLED -> {
                if (rollout.getFinished() != null) {
                    return false;
                }
            }
            default -> {
                return false;
            }
        }
        rollout.setFinished(this.now());
        LOG.info("Rollout [id='{}'] ended: {}", rollout.getId(), rollout.getState());
        return true;
    }

    /** Completes the change request of an ended rollout (succeeded only if all targets succeeded or were skipped). */
    static void reportEnd(ChangeRequestCompletion changeRequestCompletion, ServiceRollout rollout) {
        if (rollout.getChangeRequestId() == null || rollout.getFinished() == null) {
            return;
        }
        var detail = "Rollout " + rollout.getId() + " " + rollout.getState() + ": "
                + rollout.countTargets(ServiceRolloutTargetState.SUCCEEDED) + " succeeded, "
                + rollout.countTargets(ServiceRolloutTargetState.FAILED) + " failed, "
                + rollout.countTargets(ServiceRolloutTargetState.SKIPPED) + " skipped"
                + (rollout.getStateMessage() == null ? "" : " (" + rollout.getStateMessage() + ")");
        try {
            changeRequestCompletion.complete(rollout.getChangeRequestId(),
                    rollout.getState() == ServiceRolloutState.COMPLETED, truncate(detail));
        } catch (RuntimeException e) {
            LOG.error("Rollout [id='{}']: completing change request [id='{}'] failed ({})", rollout.getId(),
                    rollout.getChangeRequestId(), e.getClass().getSimpleName());
        }
    }

    // ---- Helpers ---------------------------------------------------------------------------------------------------

    private void finish(ServiceRolloutTarget target, ServiceRolloutTargetState state, String message) {
        target.setState(state);
        target.setMessage(message == null ? null : truncate(message));
        target.setFinishedAt(this.now());
    }

    private ServiceRollout save(ServiceRollout rollout) {
        return this.serviceRolloutJpaRepository.save(rollout);
    }

    private Date now() {
        return Date.from(this.clock.instant());
    }

    static String truncate(String message) {
        return message.length() <= 1000 ? message : message.substring(0, 997) + "...";
    }

    /**
     * Message of an exception for the target. Only messages of SLM exceptions and response status reasons are used:
     * messages of client exceptions (Keycloak, HTTP) may contain tokens.
     */
    static String describe(Exception e) {
        if (e instanceof ResponseStatusException rse) {
            return rse.getReason() != null ? rse.getReason() : rse.getStatusCode().toString();
        }
        if (e.getClass().getName().startsWith("org.eclipse.slm.") && e.getMessage() != null) {
            return e.getMessage();
        }
        return e.getClass().getSimpleName();
    }
}
