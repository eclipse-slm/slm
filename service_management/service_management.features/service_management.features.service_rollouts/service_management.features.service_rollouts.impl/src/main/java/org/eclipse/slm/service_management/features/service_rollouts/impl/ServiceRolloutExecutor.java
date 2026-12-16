package org.eclipse.slm.service_management.features.service_rollouts.impl;

import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceJobRun;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrder;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrderResult;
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
import org.springframework.beans.factory.annotation.Value;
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

/**
 * Runs the rollouts in the background. Each tick ({@code service-management.rollouts.executor-interval-ms}) handles
 * every active rollout (and cancelled ones with running targets):
 * <ol>
 *     <li>{@code PENDING} becomes {@code RUNNING}.</li>
 *     <li>Running targets are synced with their update job: running while the job is registered in the
 *     {@link ServiceJobRegistry}, then the result of its service order decides ({@code SUCCEEDED} / {@code FAILED}).
 *     If neither the job nor the order is found for {@link #LOST_RESULT_TIMEOUT} (job dropped as stale, service
 *     restarted), the target fails. A successful job only counts once its post-deployment verification passed
 *     ({@link ServiceRolloutTargetVerification}); an automatic rollback by the verification fails the target and
 *     pauses the rollout regardless of {@code maxFailures}.</li>
 *     <li>Once {@code maxFailures} targets failed (since the last resume) a running rollout pauses.</li>
 *     <li>A running rollout starts pending targets while fewer than {@code maxParallel} run. Starting is claim, start,
 *     link (see {@link #startTarget}), so a started job is always found again (orphan recovery in
 *     {@link #syncTarget}).</li>
 *     <li>A rollout without pending or running targets ends: {@code COMPLETED}, or {@code FAILED} if a target
 *     failed.</li>
 * </ol>
 *
 * <p>All state is in the database; only the creator's JWT is kept in memory ({@link ServiceRolloutCredentials}). If it
 * is missing (restart) or about to expire, the rollout pauses until the creator resumes it. The token is dropped as soon
 * as the rollout ends (completed, failed, cancelled) or has been paused for longer than
 * {@code service-management.rollouts.paused-token-retention-minutes} (default 60); a resume stores the token of the
 * resume request. Optimistic locking
 * conflicts with concurrent REST calls (pause, cancel) end the tick of that rollout; the next tick continues.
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

    static final String MESSAGE_NO_ACCESS =
            "Service instance not found or the creator of the rollout has no access to it";
    static final String MESSAGE_CREDENTIALS_MISSING = "The authorization of the rollout expired or was lost by a "
            + "restart of the service management. Resume the rollout to continue.";
    static final String MESSAGE_CANCELLED = "Cancelled";
    static final String MESSAGE_VERIFICATION_PENDING = "Job succeeded, waiting for the post-deployment verification";
    static final String MESSAGE_RESULT_LOST = "No result of the job received (dropped as stale or the service "
            + "management restarted)";

    private final ServiceRolloutJpaRepository serviceRolloutJpaRepository;

    private final ServiceRolloutPlanner serviceRolloutPlanner;

    private final ServiceRolloutCredentials serviceRolloutCredentials;

    private final ServiceInstancesHandler serviceInstancesHandler;

    private final ServiceOfferingHandler serviceOfferingHandler;

    private final ServiceJobRegistry serviceJobRegistry;

    private final ServiceOrderJpaRepository serviceOrderJpaRepository;

    /** A rollout paused for longer than this drops its token; resuming it stores the token of the resume request. */
    private final Duration pausedTokenRetention;

    private final ServiceRolloutTargetVerification targetVerification;

    private final Clock clock;

    @Autowired
    public ServiceRolloutExecutor(ServiceRolloutJpaRepository serviceRolloutJpaRepository,
                                  ServiceRolloutPlanner serviceRolloutPlanner,
                                  ServiceRolloutCredentials serviceRolloutCredentials,
                                  ServiceInstancesHandler serviceInstancesHandler,
                                  ServiceOfferingHandler serviceOfferingHandler,
                                  ServiceJobRegistry serviceJobRegistry,
                                  ServiceOrderJpaRepository serviceOrderJpaRepository,
                                  @Value("${service-management.rollouts.paused-token-retention-minutes:60}")
                                  long pausedTokenRetentionMinutes,
                                  ObjectProvider<ServiceRolloutTargetVerification> targetVerification) {
        this(serviceRolloutJpaRepository, serviceRolloutPlanner, serviceRolloutCredentials, serviceInstancesHandler,
                serviceOfferingHandler, serviceJobRegistry, serviceOrderJpaRepository,
                Duration.ofMinutes(pausedTokenRetentionMinutes),
                targetVerification.getIfAvailable(() -> ServiceRolloutTargetVerification.NONE), Clock.systemUTC());
    }

    ServiceRolloutExecutor(ServiceRolloutJpaRepository serviceRolloutJpaRepository,
                           ServiceRolloutPlanner serviceRolloutPlanner,
                           ServiceRolloutCredentials serviceRolloutCredentials,
                           ServiceInstancesHandler serviceInstancesHandler,
                           ServiceOfferingHandler serviceOfferingHandler,
                           ServiceJobRegistry serviceJobRegistry,
                           ServiceOrderJpaRepository serviceOrderJpaRepository,
                           Duration pausedTokenRetention,
                           ServiceRolloutTargetVerification targetVerification,
                           Clock clock) {
        this.serviceRolloutJpaRepository = serviceRolloutJpaRepository;
        this.serviceRolloutPlanner = serviceRolloutPlanner;
        this.serviceRolloutCredentials = serviceRolloutCredentials;
        this.serviceInstancesHandler = serviceInstancesHandler;
        this.serviceOfferingHandler = serviceOfferingHandler;
        this.serviceJobRegistry = serviceJobRegistry;
        this.serviceOrderJpaRepository = serviceOrderJpaRepository;
        this.pausedTokenRetention = pausedTokenRetention;
        this.targetVerification = targetVerification;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${service-management.rollouts.executor-interval-ms:10000}",
            initialDelayString = "${service-management.rollouts.executor-interval-ms:10000}")
    public void tick() {
        var rollouts = new ArrayList<>(this.serviceRolloutJpaRepository.findByStateIn(
                List.of(ServiceRolloutState.PENDING, ServiceRolloutState.RUNNING, ServiceRolloutState.PAUSED)));
        rollouts.addAll(this.serviceRolloutJpaRepository.findByStateWithTargetInState(
                ServiceRolloutState.CANCELLED, ServiceRolloutTargetState.RUNNING));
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
            if (target.getState() == ServiceRolloutTargetState.RUNNING) {
                this.syncTarget(rollout, target);
            }
        }
        this.pauseOnFailures(rollout);
        rollout = this.save(rollout);

        if (rollout.getState() == ServiceRolloutState.RUNNING) {
            rollout = this.startPendingTargets(rollout);
        }

        if (this.complete(rollout)) {
            rollout = this.save(rollout);
        }
        this.dropTokenIfPausedTooLong(rollout);
    }

    /** A rollout paused for longer than the retention does not keep its token (resume stores a new one). */
    private void dropTokenIfPausedTooLong(ServiceRollout rollout) {
        if (rollout.getState() != ServiceRolloutState.PAUSED) {
            return;
        }
        var pausedAt = rollout.getPausedAt();
        if (pausedAt == null || !pausedAt.toInstant().plus(this.pausedTokenRetention).isAfter(this.clock.instant())) {
            this.serviceRolloutCredentials.discard(rollout.getId());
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
            if (order.isPresent()) {
                target.setServiceOrderId(order.get().getId());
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
        for (var targetId : pendingIds) {
            if (rollout.getState() != ServiceRolloutState.RUNNING
                    || rollout.countTargets(ServiceRolloutTargetState.RUNNING) >= rollout.getMaxParallel()) {
                break;
            }
            var jwt = this.serviceRolloutCredentials.get(rollout.getId());
            if (jwt.isEmpty()) {
                rollout.pause(MESSAGE_CREDENTIALS_MISSING, this.now());
                LOG.info("Rollout [id='{}'] paused: authorization missing or expiring", rollout.getId());
                return this.save(rollout);
            }
            rollout = this.startTarget(rollout, targetId, jwt.get());
            this.pauseOnFailures(rollout);
            rollout = this.save(rollout);
        }
        return rollout;
    }

    /**
     * Checks a pending target and starts its update / rollback with the creator's JWT. The access to the instance is
     * checked again with that JWT, i.e. with the groups / roles in that token: a revoked access is only noticed once
     * the rollout runs with a newer token (resume). Checks that cannot be evaluated (e.g. offering lookup
     * failed) or another running operation of the instance leave the target pending for the next tick.
     *
     * <p>Claim, start, link: the target is saved as {@code RUNNING} without job before the operation is started, and
     * the job (service order of the update) is linked right after. If the link is lost, {@link #syncTarget} finds the
     * job again.
     */
    ServiceRollout startTarget(ServiceRollout rollout, UUID targetId, JwtAuthenticationToken jwt) {
        var target = rollout.getTarget(targetId);

        ServiceInstance instance;
        try {
            instance = this.serviceInstancesHandler.getServiceInstanceOfUser(target.getServiceInstanceId(), jwt);
        } catch (ServiceInstanceNotFoundException e) {
            this.finish(target, ServiceRolloutTargetState.FAILED, MESSAGE_NO_ACCESS);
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
        try {
            offering = this.serviceOfferingHandler.getServiceOfferingById(rollout.getServiceOfferingId());
            to = this.serviceRolloutPlanner.resolveTargetVersion(rollout, instance, offering, jwt);
        } catch (Exception e) {
            LOG.warn("Rollout [id='{}']: target version of service instance [id='{}'] not resolved ({}), retrying",
                    rollout.getId(), instance.getId(), describe(e));
            return rollout;
        }
        target.setFromServiceOfferingVersionId(instance.getServiceOfferingVersionId());
        target.setFromVersion(ServiceRolloutPlanner.versionLabel(offering, instance.getServiceOfferingVersionId()));
        if (to.isEmpty()) {
            this.finish(target, ServiceRolloutTargetState.SKIPPED, ServiceRolloutPlanner.MESSAGE_NO_PREVIOUS_VERSION);
            return rollout;
        }
        target.setToServiceOfferingVersionId(to.get().getId());
        target.setToVersion(to.get().getVersion());
        if (to.get().getId().equals(instance.getServiceOfferingVersionId())) {
            this.finish(target, ServiceRolloutTargetState.SKIPPED, ServiceRolloutPlanner.MESSAGE_ALREADY_ON_VERSION);
            return rollout;
        }
        boolean mayRollBack;
        try {
            mayRollBack = this.serviceRolloutPlanner.mayRollBackTo(rollout, instance, to.get(), jwt);
        } catch (Exception e) {
            LOG.warn("Rollout [id='{}']: history of service instance [id='{}'] not read ({}), retrying",
                    rollout.getId(), instance.getId(), describe(e));
            return rollout;
        }
        if (!mayRollBack) {
            this.finish(target, ServiceRolloutTargetState.SKIPPED, ServiceRolloutPlanner.MESSAGE_VERSION_NEVER_RAN);
            return rollout;
        }
        var check = this.serviceRolloutPlanner.check(rollout, target, instance);
        switch (check.decision()) {
            case SKIP -> {
                this.finish(target, ServiceRolloutTargetState.SKIPPED, check.message());
                return rollout;
            }
            case BLOCK -> {
                this.finish(target, ServiceRolloutTargetState.FAILED, check.message());
                return rollout;
            }
            case ALLOW -> target.setMessage(check.message());
        }

        // Claim
        var now = this.now();
        target.setState(ServiceRolloutTargetState.RUNNING);
        target.setStartedAt(now);
        target.setLastSeenRunningAt(now);
        target.setServiceOrderId(null);
        target.setAnsibleJobId(null);
        rollout = this.save(rollout);
        target = rollout.getTarget(targetId);

        // Start
        try {
            if (rollout.getMode() == ServiceRolloutMode.UPDATE_TO_VERSION) {
                this.serviceInstancesHandler.updateServiceInstanceToVersion(instance.getId(),
                        target.getToServiceOfferingVersionId(), this.reasonOf(rollout), jwt);
            } else {
                this.serviceInstancesHandler.rollbackServiceInstance(instance.getId(),
                        target.getToServiceOfferingVersionId(), this.reasonOf(rollout), jwt);
            }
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
        this.serviceRolloutCredentials.discard(rollout.getId());
        LOG.info("Rollout [id='{}'] ended: {}", rollout.getId(), rollout.getState());
        return true;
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
