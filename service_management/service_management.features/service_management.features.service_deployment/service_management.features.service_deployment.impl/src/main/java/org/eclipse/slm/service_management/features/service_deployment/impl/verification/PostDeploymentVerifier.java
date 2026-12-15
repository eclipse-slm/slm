package org.eclipse.slm.service_management.features.service_deployment.impl.verification;

import org.eclipse.slm.service_management.features.service_deployment.api.checks.CheckMode;
import org.eclipse.slm.service_management.features.service_deployment.api.checks.CheckResult;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.Date;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Verifies an update during the observation window of the {@link PostDeploymentCheckRule} of its version: the CHECK
 * action of the capability is run at the rule's interval; if a check fails (or errors, if the rule says so), the
 * instance is rolled back to its previous version. The state lives on the order ({@link VerificationState}, deadline,
 * time of the last check), so a restart of the service continues the window.
 *
 * <p>No verification after a rollback, so the two versions cannot roll each other back. The checks and the rollback
 * run as the service account of the service management (no user token exists minutes after the update); the
 * original user is kept in the order of the update.
 */
@Component
public class PostDeploymentVerifier {

    private static final Logger LOG = LoggerFactory.getLogger(PostDeploymentVerifier.class);

    private final ServiceOrderJpaRepository serviceOrderJpaRepository;
    private final ServiceInstancePersistence serviceInstancePersistence;
    private final ServiceOfferingHandler serviceOfferingHandler;
    private final ServiceCheckRunner serviceCheckRunner;
    private final ServiceUpdateHandler serviceUpdateHandler;
    private final Supplier<JwtAuthenticationToken> systemAuthentication;
    private final Clock clock;

    /** Orders with a check in flight. */
    private final Set<UUID> inFlight = ConcurrentHashMap.newKeySet();

    @Autowired
    public PostDeploymentVerifier(ServiceOrderJpaRepository serviceOrderJpaRepository,
                                  ServiceInstancePersistence serviceInstancePersistence,
                                  ServiceOfferingHandler serviceOfferingHandler,
                                  ServiceCheckRunner serviceCheckRunner,
                                  ServiceUpdateHandler serviceUpdateHandler,
                                  @Qualifier("systemAuthenticationSupplier") Supplier<JwtAuthenticationToken> systemAuthentication) {
        this(serviceOrderJpaRepository, serviceInstancePersistence, serviceOfferingHandler, serviceCheckRunner,
                serviceUpdateHandler, systemAuthentication, Clock.systemUTC());
    }

    PostDeploymentVerifier(ServiceOrderJpaRepository serviceOrderJpaRepository,
                           ServiceInstancePersistence serviceInstancePersistence,
                           ServiceOfferingHandler serviceOfferingHandler, ServiceCheckRunner serviceCheckRunner,
                           ServiceUpdateHandler serviceUpdateHandler,
                           Supplier<JwtAuthenticationToken> systemAuthentication, Clock clock) {
        this.serviceOrderJpaRepository = serviceOrderJpaRepository;
        this.serviceInstancePersistence = serviceInstancePersistence;
        this.serviceOfferingHandler = serviceOfferingHandler;
        this.serviceCheckRunner = serviceCheckRunner;
        this.serviceUpdateHandler = serviceUpdateHandler;
        this.systemAuthentication = systemAuthentication;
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

    void process(ServiceOrder order) throws Exception {
        if (this.inFlight.contains(order.getId())) {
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
            this.finish(order, VerificationState.PASSED);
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

        order.setLastCheckAt(now);
        this.serviceOrderJpaRepository.save(order);
        this.inFlight.add(order.getId());
        var spec = new CheckSpec(CheckMode.ALL_PASSED_DURING_WINDOW, rule.getParameters(), rule.getIntervalSeconds(),
                rule.getWindowMinutes(), null);
        this.serviceCheckRunner.runOnce(this.systemAuthentication.get(), serviceInstance, spec)
                .whenComplete((result, error) -> {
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
        if (result == CheckResult.PASSED || (result == CheckResult.ERROR && !rule.getRollbackOnError())) {
            return;
        }
        var order = this.serviceOrderJpaRepository.findById(orderId).orElse(null);
        if (order == null || order.getVerificationState() != VerificationState.PENDING) {
            return;
        }
        this.finish(order, VerificationState.FAILED);
        this.rollback(order, result);
    }

    private void rollback(ServiceOrder order, CheckResult result) throws Exception {
        var serviceInstance = this.serviceInstancePersistence.getByIdUnfiltered(order.getServiceInstanceId()).orElse(null);
        if (serviceInstance == null) {
            return;
        }
        var orders = this.serviceOrderJpaRepository.findByServiceInstanceId(serviceInstance.getId());
        var targetVersionId = ServiceInstancesHandler.defaultRollbackTarget(orders).orElse(null);
        var serviceOffering = this.serviceOfferingHandler.getServiceOfferingById(serviceInstance.getServiceOfferingId());
        var targetVersion = targetVersionId == null ? null : serviceOffering.hasVersionWithId(targetVersionId).orElse(null);
        if (targetVersion == null) {
            LOG.error("Post-deployment check of service instance [id='{}'] {}, but there is no previous version to "
                    + "roll back to", serviceInstance.getId(), result);
            return;
        }
        var reason = "Automatic rollback: post-deployment check " + result + " (update order " + order.getId() + ")";
        LOG.warn("Service instance [id='{}']: {}", serviceInstance.getId(), reason);
        this.serviceUpdateHandler.updateServiceInstance(this.systemAuthentication.get(), serviceInstance, targetVersion,
                ServiceOrderType.ROLLBACK, reason);
    }

    private void finish(ServiceOrder order, VerificationState state) {
        order.setVerificationState(state);
        this.serviceOrderJpaRepository.save(order);
    }
}
