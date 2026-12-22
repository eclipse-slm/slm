package org.eclipse.slm.service_management.features.service_deployment.impl.verification;

import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrderResult;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstance;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedJobType;
import org.eclipse.slm.service_management.features.service_deployment.impl.gates.JobGateService;
import org.eclipse.slm.service_management.features.service_deployment.api.checks.CheckResult;
import org.eclipse.slm.service_management.features.service_deployment.api.provenance.ChangeLogActor;
import org.eclipse.slm.service_management.features.service_deployment.api.provenance.ChangeLogActorType;
import org.eclipse.slm.service_management.features.service_deployment.api.provenance.ChangeLogEntry;
import org.eclipse.slm.service_management.features.service_deployment.api.provenance.ChangeLogEvidence;
import org.eclipse.slm.service_management.features.service_deployment.impl.provenance.ChangeLogServiceImpl;
import org.eclipse.slm.service_management.features.service_deployment.api.checks.CheckSpec;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrder;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrderType;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.VerificationState;
import org.eclipse.slm.service_management.features.service_deployment.impl.checks.ServiceCheckRunner;
import org.eclipse.slm.service_management.features.service_deployment.impl.deployment.ServiceOrderJpaRepository;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancePersistence;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancesHandler;
import org.eclipse.slm.service_management.features.service_deployment.impl.update.ServiceUpdateHandler;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.PostDeploymentCheckRule;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferings.ServiceOfferingHandler;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestAction;
import org.eclipse.slm.service_management.features.change_requests.api.Trigger;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ChangeRequestCompletion;
import org.eclipse.slm.service_management.features.change_requests.api.spi.SystemChangeRequests;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersion;
import org.springframework.beans.factory.ObjectProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.eclipse.slm.service_management.features.service_deployment.api.events.ServiceInstanceEventType;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstanceEventMessageSender;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.Date;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Verifies an update during the observation window of the {@link PostDeploymentCheckRule} of its version: the CHECK
 * action of the capability is run at the rule's interval; if a check fails, the instance is rolled back to its
 * previous version. A check that could not run (ERROR) never rolls back: the order then ends INCONCLUSIVE (no check
 * passed, or the last one could not run) with a reason and a notification of the owners. A new job on the instance
 * (update, rollback, undeploy) aborts the window. The state lives on the order ({@link VerificationState}, deadline,
 * time of the last check), so a restart of the service continues the window.
 *
 * <p>No verification after a rollback, so the two versions cannot roll each other back. The checks and the rollback
 * run as the service account of the service management (no user token exists minutes after the update); the
 * user whose rights were checked is kept as {@code onBehalfOf} of the rollback order.
 */
@Component
public class PostDeploymentVerifier {

    /** Recorded as trigger of automatic rollbacks. */
    public static final String SYSTEM_ACTOR = "system:post-deployment-check";

    /** The rule that allows the automatic rollback without a person, recorded as approver of its change request. */
    static final String APPROVER_REF = "rule:post-deployment-check";

    private static final Logger LOG = LoggerFactory.getLogger(PostDeploymentVerifier.class);

    private final ServiceOrderJpaRepository serviceOrderJpaRepository;
    private final ServiceInstancePersistence serviceInstancePersistence;
    private final ServiceOfferingHandler serviceOfferingHandler;
    private final ServiceCheckRunner serviceCheckRunner;
    private final ServiceUpdateHandler serviceUpdateHandler;
    private final Supplier<JwtAuthenticationToken> systemAuthentication;
    private final ServiceInstanceEventMessageSender eventMessageSender;
    private final Clock clock;
    private final JobGateService jobGateService;

    /** Change log of the instances; optional so that unit tests need not provide it. */
    private ChangeLogServiceImpl changeLogService;

    @Autowired(required = false)
    public void setChangeLogService(ChangeLogServiceImpl changeLogService) {
        this.changeLogService = changeLogService;
    }

    private ObjectProvider<SystemChangeRequests> systemChangeRequests;
    private ObjectProvider<ChangeRequestCompletion> changeRequestCompletion;

    @Autowired(required = false)
    void setChangeRequests(ObjectProvider<SystemChangeRequests> systemChangeRequests,
                           ObjectProvider<ChangeRequestCompletion> changeRequestCompletion) {
        this.systemChangeRequests = systemChangeRequests;
        this.changeRequestCompletion = changeRequestCompletion;
    }

    /** Orders with a check in flight. */
    private final Set<UUID> inFlight = ConcurrentHashMap.newKeySet();

    @Autowired
    public PostDeploymentVerifier(ServiceOrderJpaRepository serviceOrderJpaRepository,
                                  ServiceInstancePersistence serviceInstancePersistence,
                                  ServiceOfferingHandler serviceOfferingHandler,
                                  ServiceCheckRunner serviceCheckRunner,
                                  ServiceUpdateHandler serviceUpdateHandler,
                                  @Qualifier("systemAuthenticationSupplier") Supplier<JwtAuthenticationToken> systemAuthentication,
                                  ServiceInstanceEventMessageSender eventMessageSender,
                                  JobGateService jobGateService) {
        this(serviceOrderJpaRepository, serviceInstancePersistence, serviceOfferingHandler, serviceCheckRunner,
                serviceUpdateHandler, systemAuthentication, eventMessageSender, jobGateService, Clock.systemUTC());
    }

    PostDeploymentVerifier(ServiceOrderJpaRepository serviceOrderJpaRepository,
                           ServiceInstancePersistence serviceInstancePersistence,
                           ServiceOfferingHandler serviceOfferingHandler, ServiceCheckRunner serviceCheckRunner,
                           ServiceUpdateHandler serviceUpdateHandler,
                           Supplier<JwtAuthenticationToken> systemAuthentication,
                           ServiceInstanceEventMessageSender eventMessageSender, JobGateService jobGateService,
                           Clock clock) {
        this.jobGateService = jobGateService;
        this.serviceOrderJpaRepository = serviceOrderJpaRepository;
        this.serviceInstancePersistence = serviceInstancePersistence;
        this.serviceOfferingHandler = serviceOfferingHandler;
        this.serviceCheckRunner = serviceCheckRunner;
        this.serviceUpdateHandler = serviceUpdateHandler;
        this.systemAuthentication = systemAuthentication;
        this.eventMessageSender = eventMessageSender;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${service-management.verification.tick-ms:10000}",
            initialDelayString = "${service-management.verification.tick-ms:10000}")
    public void tick() {
        for (var order : this.serviceOrderJpaRepository.findByVerificationState(VerificationState.PENDING)) {
            try {
                this.process(order);
            } catch (Exception e) {
                // Class name only: messages of Keycloak / client exceptions may contain tokens
                LOG.warn("Verification of order [id='{}'] failed ({})", order.getId(), e.getClass().getSimpleName());
            }
        }
    }

    void process(ServiceOrder listedOrder) throws Exception {
        if (this.inFlight.contains(listedOrder.getId())) {
            return;
        }
        // The listed copy may be stale (a check result may have been saved since): work on the stored order
        var order = this.serviceOrderJpaRepository.findById(listedOrder.getId()).orElse(null);
        if (order == null || order.getVerificationState() != VerificationState.PENDING) {
            return;
        }
        var now = new Date(this.clock.millis());
        var optionalInstance = this.serviceInstancePersistence.getByIdUnfiltered(order.getServiceInstanceId());
        if (optionalInstance.isEmpty()
                || !order.getServiceOfferingVersionId().equals(optionalInstance.get().getServiceOfferingVersionId())) {
            // deleted or changed meanwhile
            this.finish(order, VerificationState.ABORTED);
            return;
        }
        var serviceInstance = optionalInstance.get();
        if (!now.before(order.getVerificationDeadline())) {
            if (order.getVerificationPassedChecks() > 0 && !"ERROR".equals(order.getVerificationLastResult())) {
                this.finish(order, VerificationState.PASSED);
            } else {
                // No check passed, or the last one could not run (e.g. the device became unreachable): the version is
                // not verified. No automatic rollback, but visible in the history and as notification.
                order.setReason("Not verified: " + (order.getVerificationPassedChecks() > 0
                        ? "the last post-deployment check could not run"
                        : "no post-deployment check run finished within the window (the check could not run)")
                        + ". The version stays installed.");
                this.finish(order, VerificationState.INCONCLUSIVE);
                this.notifyNeedsAttention(serviceInstance, order);
            }
            return;
        }
        var rule = this.serviceOfferingHandler.getServiceOfferingById(serviceInstance.getServiceOfferingId())
                .hasVersionWithId(order.getServiceOfferingVersionId())
                .map(v -> v.getPostDeploymentCheck()).orElse(null);
        if (rule == null) {
            this.finish(order, VerificationState.ABORTED);
            return;
        }
        if (order.getLastCheckAt() != null
                && now.getTime() - order.getLastCheckAt().getTime() < rule.getIntervalSeconds() * 1000L) {
            return;
        }

        // Get the token first: a failing token request must not leave the order marked as in flight
        var token = this.systemAuthentication.get();
        order.setLastCheckAt(now);
        this.serviceOrderJpaRepository.save(order);
        this.inFlight.add(order.getId());
        var spec = new CheckSpec(rule.getParameters());
        java.util.concurrent.CompletableFuture<CheckResult> future;
        try {
            future = this.serviceCheckRunner.runOnce(token, serviceInstance, spec, onBehalfOfOf(order));
        } catch (RuntimeException | Error e) {
            this.inFlight.remove(order.getId());
            throw e;
        }
        future.whenCompleteAsync((result, error) -> {
                    try {
                        this.onCheckResult(order.getId(), error != null ? CheckResult.ERROR : result, rule);
                    } catch (Exception e) {
                        LOG.warn("Evaluating the check of order [id='{}'] failed ({})", order.getId(),
                                e.getClass().getSimpleName());
                    } finally {
                        this.inFlight.remove(order.getId());
                    }
                });
    }

    void onCheckResult(UUID orderId, CheckResult result, PostDeploymentCheckRule rule) throws Exception {
        var order = this.serviceOrderJpaRepository.findById(orderId).orElse(null);
        if (order == null || order.getVerificationState() != VerificationState.PENDING) {
            return;
        }
        var currentInstance = this.serviceInstancePersistence.getByIdUnfiltered(order.getServiceInstanceId()).orElse(null);
        if (currentInstance == null
                || !order.getServiceOfferingVersionId().equals(currentInstance.getServiceOfferingVersionId())) {
            // The result belongs to a version the instance no longer runs on (changed while the check was running)
            this.finish(order, VerificationState.ABORTED);
            return;
        }
        if (result == CheckResult.PASSED) {
            order.setVerificationPassedChecks(order.getVerificationPassedChecks() + 1);
            order.setVerificationLastResult("PASSED");
            this.serviceOrderJpaRepository.save(order);
            return;
        }
        if (result == CheckResult.ERROR) {
            // The check could not run: no rollback; the window only ends verified if the last check passed again
            order.setVerificationLastResult("ERROR");
            this.serviceOrderJpaRepository.save(order);
            return;
        }
        // before finish: the change log entry of the verification takes the last result from the order
        order.setVerificationLastResult("FAILED");
        this.finish(order, VerificationState.FAILED);
        this.rollback(order, result);
    }

    private void rollback(ServiceOrder order, CheckResult result) throws Exception {
        var serviceInstance = this.serviceInstancePersistence.getByIdUnfiltered(order.getServiceInstanceId()).orElse(null);
        if (serviceInstance == null) {
            return;
        }
        var orders = this.serviceOrderJpaRepository.findByServiceInstanceId(serviceInstance.getId());
        // An update that only changed option values goes back to the previous values, not to the previous version
        var targetVersionId = onlyOptionsChanged(orders, order) ? order.getServiceOfferingVersionId()
                : ServiceInstancesHandler.defaultRollbackTarget(orders).orElse(null);
        var serviceOffering = this.serviceOfferingHandler.getServiceOfferingById(serviceInstance.getServiceOfferingId());
        var targetVersion = targetVersionId == null ? null : serviceOffering.hasVersionWithId(targetVersionId).orElse(null);
        if (targetVersion == null) {
            this.recordRollbackProblem(order, "Post-deployment check " + result
                    + ", but there is no previous version to roll back to");
            return;
        }
        var blocked = ServiceInstancesHandler.rollbackBlockedReason(orders, targetVersion);
        if (blocked.isPresent()) {
            this.recordRollbackProblem(order, "Post-deployment check " + result + ", but no automatic rollback: "
                    + blocked.get());
            return;
        }
        var reason = "Automatic rollback: post-deployment check " + result + " (update order " + order.getId() + ")";
        LOG.warn("Service instance [id='{}']: {}", serviceInstance.getId(), reason);
        // Not gated by the production window: it undoes the update that just ran in the window, waiting would keep
        // the failing version running. Recorded as skipped window (event GATE_BYPASSED).
        var changeRequestId = this.recordChangeRequest(order, serviceInstance, targetVersion, reason);
        this.jobGateService.recordBypass(GatedJobType.ROLLBACK, serviceInstance.getResourceId(), serviceInstance.getId(),
                onBehalfOfOf(order), changeRequestId, reason);
        try {
            var jobRun = this.serviceUpdateHandler.updateServiceInstance(this.systemAuthentication.get(),
                    serviceInstance, targetVersion, ServiceOrderType.ROLLBACK, reason,
                    onBehalfOfOf(order), changeRequestId);
            jobRun.getServiceOrder().setTriggeredBy(SYSTEM_ACTOR);
        } catch (Exception e) {
            this.completeChangeRequest(changeRequestId, "The rollback could not be started ("
                    + e.getClass().getSimpleName() + ")");
            this.recordRollbackProblem(order, "Post-deployment check " + result + ", but the rollback could not be "
                    + "started (" + e.getClass().getSimpleName() + ")");
        }
    }

    /** Whether the instance already ran the version of the order before it, with other option values. */
    static boolean onlyOptionsChanged(List<ServiceOrder> orders, ServiceOrder order) {
        return orders.stream()
                .filter(o -> o.getServiceOrderResult() == ServiceOrderResult.SUCCESSFULL
                        && !o.getId().equals(order.getId()) && o.getCreated().before(order.getCreated()))
                .max(java.util.Comparator.comparing(ServiceOrder::getCreated))
                .filter(previous -> order.getServiceOfferingVersionId().equals(previous.getServiceOfferingVersionId()))
                .filter(previous -> !Set.copyOf(previous.getServiceOptionValues())
                        .equals(Set.copyOf(order.getServiceOptionValues())))
                .isPresent();
    }

    /**
     * The rollback as change request of the SLM itself, so that the change history of the instance shows it like any
     * other change. Best effort: without change requests (or if recording fails) the rollback still runs, then with the
     * change request of the failed update as before.
     */
    private UUID recordChangeRequest(ServiceOrder order, ServiceInstance serviceInstance,
                                     ServiceOfferingVersion targetVersion, String reason) {
        var provider = this.systemChangeRequests == null ? null : this.systemChangeRequests.getIfAvailable();
        if (provider == null) {
            return order.getChangeRequestId();
        }
        try {
            var ownerGroups = this.serviceInstancePersistence.getOwnerGroups(serviceInstance.getId());
            var change = provider.recordStarted(new SystemChangeRequests.SystemChange(ChangeRequestAction.ROLLBACK,
                    "Automatic rollback of " + serviceInstance.getId(), reason, APPROVER_REF, SYSTEM_ACTOR,
                    onBehalfOfOf(order), new Trigger("POST_DEPLOYMENT_CHECK", order.getId().toString()),
                    order.getChangeRequestId(), serviceInstance.getResourceId(), serviceInstance.getId(),
                    serviceInstance.getServiceOfferingId(), order.getServiceOfferingVersionId(),
                    targetVersion.getId(), ownerGroups == null ? List.of() : List.copyOf(ownerGroups)));
            return change.id();
        } catch (RuntimeException e) {
            LOG.warn("Change request for the automatic rollback of order [id='{}'] could not be recorded ({})",
                    order.getId(), e.getClass().getSimpleName());
            return order.getChangeRequestId();
        }
    }

    private void completeChangeRequest(UUID changeRequestId, String detail) {
        var completion = this.changeRequestCompletion == null ? null : this.changeRequestCompletion.getIfAvailable();
        if (completion != null && changeRequestId != null) {
            try {
                completion.complete(changeRequestId, false, detail);
            } catch (RuntimeException e) {
                LOG.warn("Change request [id='{}'] could not be completed ({})", changeRequestId,
                        e.getClass().getSimpleName());
            }
        }
    }

    /**
     * The user whose rights were checked when the failed update was decided: the rollback restores a version the
     * instance ran on before, but runs with the narrow system role, so it records on whose behalf it runs.
     */
    private static String onBehalfOfOf(ServiceOrder updateOrder) {
        return updateOrder.getOnBehalfOf() != null ? updateOrder.getOnBehalfOf() : updateOrder.getTriggeredBy();
    }

    /** The instance stays on the failed version: leave a trace on the order (shown in the history) and in the log. */
    private void recordRollbackProblem(ServiceOrder order, String message) {
        LOG.error("Service instance [id='{}']: {}", order.getServiceInstanceId(), message);
        order.setReason(message);
        this.serviceOrderJpaRepository.save(order);
        this.serviceInstancePersistence.getByIdUnfiltered(order.getServiceInstanceId())
                .ifPresent(instance -> this.notifyNeedsAttention(instance, order));
    }

    private void notifyNeedsAttention(ServiceInstance serviceInstance, ServiceOrder order) {
        try {
            var ownerGroups = this.serviceInstancePersistence.getOwnerGroups(serviceInstance.getId());
            this.eventMessageSender.sendMessage(serviceInstance, ServiceInstanceEventType.CHECK_NEEDS_ATTENTION, ownerGroups);
        } catch (Exception e) {
            LOG.warn("Notification for order [id='{}'] failed ({})", order.getId(), e.getClass().getSimpleName());
        }
    }

    private void finish(ServiceOrder order, VerificationState state) {
        order.setVerificationState(state);
        this.serviceOrderJpaRepository.save(order);
        if (state == VerificationState.PASSED || state == VerificationState.FAILED
                || state == VerificationState.INCONCLUSIVE) {
            this.recordVerification(order, state);
        }
    }

    /**
     * The outcome of the observation window is part of the provenance of the version: it says whether what was
     * installed was verified. Aborted windows are not recorded (a newer operation of the instance follows). Best
     * effort: a failing change log never changes the verification.
     */
    private void recordVerification(ServiceOrder order, VerificationState state) {
        if (this.changeLogService == null) {
            return;
        }
        try {
            var version = this.serviceInstancePersistence.getByIdUnfiltered(order.getServiceInstanceId())
                    .flatMap(i -> this.serviceOfferingHandler.getServiceOfferingById(i.getServiceOfferingId())
                            .hasVersionWithId(order.getServiceOfferingVersionId()))
                    .map(v -> v.getVersion()).orElse(null);
            var details = new java.util.LinkedHashMap<String, String>();
            details.put("result", state.name());
            details.put("passedChecks", String.valueOf(order.getVerificationPassedChecks()));
            if (order.getVerificationLastResult() != null) {
                details.put("lastCheckResult", order.getVerificationLastResult());
            }
            var entry = new ChangeLogEntry(
                    UUID.nameUUIDFromBytes(("verification:" + order.getId()).getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                    java.time.Instant.now(), "VERIFICATION",
                    new ChangeLogActor(ChangeLogActorType.SYSTEM, SYSTEM_ACTOR, "slm"),
                    null, order.getChangeRequestId(), null, null,
                    java.util.List.of(new ChangeLogEvidence("post-deployment-check", state.name(), null,
                            order.getReason())),
                    java.util.List.of(), null, null, null, version,
                    "Post-deployment verification " + state.name(), details, order.getId());
            if (!this.changeLogService.exists(order.getServiceInstanceId(), entry.getEntryId())) {
                this.changeLogService.appendBySlm(order.getServiceInstanceId(), entry);
            }
        } catch (Exception e) {
            LOG.warn("Change log entry of the verification of order [id='{}'] failed ({})", order.getId(),
                    e.getClass().getSimpleName());
        }
    }
}
