package org.eclipse.slm.service_management.features.service_rollouts.impl;

import org.eclipse.slm.common.utils.keycloak.KeycloakTokenUtil;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrderResult;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstance;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstanceHistoryEntry;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstanceNotFoundException;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancesHandler;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceOffering;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.ServiceOfferingNotFoundException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersion;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferings.ServiceOfferingHandler;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRollout;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutMode;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutRequest;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutState;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutTarget;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutTargetState;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Resolves the targets of a rollout (preview and create) and, for the executor, the version a target is changed to.
 * All lookups run with the user's JWT, so only instances the user can access are planned.
 */
@Component
public class ServiceRolloutPlanner {

    static final String MESSAGE_ALREADY_ON_VERSION = "Already on the target version";
    static final String MESSAGE_NO_PREVIOUS_VERSION = "No previous version to roll back to";
    static final String MESSAGE_IN_OTHER_ROLLOUT = "Part of another active rollout";
    static final String MESSAGE_VERSION_NEVER_RAN = "The target version never ran on this service instance: a rollback "
            + "(no approval needed) can only restore a version the instance ran on before, use an update instead";

    /** Realm role of agents (automated callers): they may only roll back to the previous version, on few targets. */
    public static final String ROLE_SLM_AGENT = "ROLE_slm-agent";

    private final ServiceInstancesHandler serviceInstancesHandler;

    private final ServiceOfferingHandler serviceOfferingHandler;

    private final ServiceRolloutJpaRepository serviceRolloutJpaRepository;

    private final ObjectProvider<ServiceRolloutTargetCheck> targetChecks;

    /** Upper bound of {@code maxParallel}. */
    private final int maxParallelLimit;

    /** Upper bound of the targets of a rollout (explicit instance ids, or all selected instances). */
    private final int maxTargets;

    /** Upper bound of the targets of a rollout created by a caller with the role {@code slm-agent}. */
    private final int agentMaxTargets;

    public ServiceRolloutPlanner(ServiceInstancesHandler serviceInstancesHandler,
                                 ServiceOfferingHandler serviceOfferingHandler,
                                 ServiceRolloutJpaRepository serviceRolloutJpaRepository,
                                 ObjectProvider<ServiceRolloutTargetCheck> targetChecks,
                                 @Value("${service-management.rollouts.max-parallel:20}") int maxParallelLimit,
                                 @Value("${service-management.rollouts.max-targets:1000}") int maxTargets,
                                 @Value("${service-management.rollouts.agent-max-targets:10}") int agentMaxTargets) {
        this.serviceInstancesHandler = serviceInstancesHandler;
        this.serviceOfferingHandler = serviceOfferingHandler;
        this.serviceRolloutJpaRepository = serviceRolloutJpaRepository;
        this.targetChecks = targetChecks;
        this.maxParallelLimit = maxParallelLimit;
        this.maxTargets = maxTargets;
        this.agentMaxTargets = agentMaxTargets;
    }

    /**
     * A new (not stored) rollout in state {@link ServiceRolloutState#PENDING} with its targets: {@code PENDING} or
     * {@code SKIPPED} with the reason in the message.
     *
     * @throws ResponseStatusException 400 for an invalid request (also more than the configured maximum of targets or
     *                                 of {@code maxParallel}), 403 if a caller with the role {@code slm-agent} asks
     *                                 for another mode than {@link ServiceRolloutMode#ROLLBACK_TO_PREVIOUS}, 404 if the offering or a selected instance does not
     *                                 exist or the user has no access to the instance
     */
    public ServiceRollout plan(ServiceRolloutRequest request, JwtAuthenticationToken jwtAuthenticationToken) {
        if (request.getServiceOfferingId() == null || request.getMode() == null) {
            throw badRequest("serviceOfferingId and mode are required");
        }
        var agent = isAgent(jwtAuthenticationToken);
        if (agent && request.getMode() != ServiceRolloutMode.ROLLBACK_TO_PREVIOUS) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Callers with the role slm-agent can only create rollouts with mode ROLLBACK_TO_PREVIOUS");
        }
        var maxTargets = agent ? Math.min(this.agentMaxTargets, this.maxTargets) : this.maxTargets;
        var offering = this.getOffering(request.getServiceOfferingId());
        if (needsTargetVersion(request.getMode())) {
            if (request.getTargetServiceOfferingVersionId() == null) {
                throw badRequest("targetServiceOfferingVersionId is required for mode " + request.getMode());
            }
            if (offering.hasVersionWithId(request.getTargetServiceOfferingVersionId()).isEmpty()) {
                throw badRequest("Service offering '" + offering.getId() + "' has no version with id '"
                        + request.getTargetServiceOfferingVersionId() + "'");
            }
        }
        var maxParallel = request.getMaxParallel() == null ? 1 : request.getMaxParallel();
        var maxFailures = request.getMaxFailures() == null ? 1 : request.getMaxFailures();
        if (maxParallel < 1 || maxFailures < 1) {
            throw badRequest("maxParallel and maxFailures must be at least 1");
        }
        if (maxParallel > this.maxParallelLimit) {
            throw badRequest("maxParallel must not be greater than " + this.maxParallelLimit);
        }
        if (request.getServiceInstanceIds() != null
                && new HashSet<>(request.getServiceInstanceIds()).size() > maxTargets) {
            throw badRequest(tooManyTargets(maxTargets, agent));
        }
        if (request.getReason() != null && request.getReason().length() > 1000) {
            throw badRequest("reason must not be longer than 1000 characters");
        }

        var rollout = new ServiceRollout();
        rollout.setServiceOfferingId(offering.getId());
        rollout.setMode(request.getMode());
        rollout.setTargetServiceOfferingVersionId(
                needsTargetVersion(request.getMode()) ? request.getTargetServiceOfferingVersionId() : null);
        rollout.setCurrentServiceOfferingVersionId(request.getCurrentServiceOfferingVersionId());
        rollout.setMaxParallel(maxParallel);
        rollout.setMaxFailures(maxFailures);
        rollout.setReason(request.getReason());
        rollout.setCreatedBy(KeycloakTokenUtil.getUserUuid(jwtAuthenticationToken));

        var instances = this.selectInstances(request, offering, rollout, jwtAuthenticationToken);
        if (instances.size() > maxTargets) {
            throw badRequest(tooManyTargets(maxTargets, agent) + " (" + instances.size() + " selected), select fewer instances or "
                    + "filter by the current version");
        }
        var busy = new HashSet<>(this.serviceRolloutJpaRepository.findServiceInstanceIdsOfTargets(
                List.of(ServiceRolloutState.PENDING, ServiceRolloutState.RUNNING, ServiceRolloutState.PAUSED),
                List.of(ServiceRolloutTargetState.PENDING, ServiceRolloutTargetState.RUNNING)));

        var position = 0;
        for (var instance : instances) {
            var target = new ServiceRolloutTarget();
            target.setPosition(position++);
            target.setServiceInstanceId(instance.getId());
            target.setResourceId(instance.getResourceId());
            target.setFromServiceOfferingVersionId(instance.getServiceOfferingVersionId());
            target.setFromVersion(versionLabel(offering, instance.getServiceOfferingVersionId()));
            rollout.getTargets().add(target);

            if (busy.contains(instance.getId())) {
                skip(target, MESSAGE_IN_OTHER_ROLLOUT);
                continue;
            }
            Optional<ServiceOfferingVersion> to;
            try {
                to = this.resolveTargetVersion(rollout, instance, offering, jwtAuthenticationToken);
            } catch (ServiceInstanceNotFoundException | ServiceOfferingNotFoundException e) {
                skip(target, e.getMessage());
                continue;
            }
            if (to.isEmpty()) {
                skip(target, MESSAGE_NO_PREVIOUS_VERSION);
                continue;
            }
            target.setToServiceOfferingVersionId(to.get().getId());
            target.setToVersion(to.get().getVersion());
            if (to.get().getId().equals(instance.getServiceOfferingVersionId())) {
                skip(target, MESSAGE_ALREADY_ON_VERSION);
                continue;
            }
            try {
                if (!this.mayRollBackTo(rollout, instance, to.get(), jwtAuthenticationToken)) {
                    skip(target, MESSAGE_VERSION_NEVER_RAN);
                    continue;
                }
            } catch (ServiceInstanceNotFoundException | ServiceOfferingNotFoundException e) {
                skip(target, e.getMessage());
                continue;
            }
            var check = this.check(rollout, target, instance);
            switch (check.decision()) {
                case SKIP, BLOCK -> skip(target, check.message());
                case ALLOW -> target.setMessage(check.message());
            }
        }
        return rollout;
    }

    private List<ServiceInstance> selectInstances(ServiceRolloutRequest request, ServiceOffering offering,
                                                  ServiceRollout rollout, JwtAuthenticationToken jwt) {
        var instances = new ArrayList<ServiceInstance>();
        if (request.getServiceInstanceIds() != null && !request.getServiceInstanceIds().isEmpty()) {
            for (var id : new LinkedHashSet<>(request.getServiceInstanceIds())) {
                ServiceInstance instance;
                try {
                    instance = this.serviceInstancesHandler.getServiceInstanceOfUser(id, jwt);
                } catch (ServiceInstanceNotFoundException e) {
                    throw new ResponseStatusException(HttpStatus.NOT_FOUND, e.getMessage());
                }
                if (!offering.getId().equals(instance.getServiceOfferingId())) {
                    throw badRequest("Service instance '" + id + "' is not an instance of service offering '"
                            + offering.getId() + "'");
                }
                instances.add(instance);
            }
        } else {
            rollout.setAllInstances(true);
            this.serviceInstancesHandler.getServiceInstancesOfUser(jwt).stream()
                    .filter(i -> offering.getId().equals(i.getServiceOfferingId()))
                    .forEach(instances::add);
        }
        if (request.getCurrentServiceOfferingVersionId() != null) {
            instances.removeIf(i -> !request.getCurrentServiceOfferingVersionId().equals(i.getServiceOfferingVersionId()));
        }
        return instances;
    }

    /**
     * The version {@code instance} is changed to: the rollout's target version, or for
     * {@link ServiceRolloutMode#ROLLBACK_TO_PREVIOUS} the default rollback target of the instance history. Empty if
     * there is no previous version.
     */
    public Optional<ServiceOfferingVersion> resolveTargetVersion(ServiceRollout rollout, ServiceInstance instance,
                                                                 ServiceOffering offering,
                                                                 JwtAuthenticationToken jwtAuthenticationToken)
            throws ServiceInstanceNotFoundException, ServiceOfferingNotFoundException {
        if (rollout.getMode() == ServiceRolloutMode.ROLLBACK_TO_PREVIOUS) {
            return this.serviceInstancesHandler.getHistoryOfServiceInstance(instance.getId(), jwtAuthenticationToken)
                    .stream()
                    .filter(ServiceInstanceHistoryEntry::getRollbackTarget)
                    .map(ServiceInstanceHistoryEntry::getServiceOfferingVersionId)
                    .filter(java.util.Objects::nonNull)
                    .findFirst()
                    .flatMap(offering::hasVersionWithId);
        }
        return offering.hasVersionWithId(rollout.getTargetServiceOfferingVersionId());
    }

    /**
     * Rollbacks need no approval, so {@link ServiceRolloutMode#ROLLBACK_TO_VERSION} may only restore a version the
     * instance ran on before (successful entry in its history). True for the other modes ({@code ROLLBACK_TO_PREVIOUS}
     * takes its version from the history anyway, updates are not restricted here).
     */
    public boolean mayRollBackTo(ServiceRollout rollout, ServiceInstance instance, ServiceOfferingVersion to,
                                 JwtAuthenticationToken jwtAuthenticationToken)
            throws ServiceInstanceNotFoundException, ServiceOfferingNotFoundException {
        if (rollout.getMode() != ServiceRolloutMode.ROLLBACK_TO_VERSION) {
            return true;
        }
        return this.serviceInstancesHandler.getHistoryOfServiceInstance(instance.getId(), jwtAuthenticationToken)
                .stream()
                .anyMatch(e -> e.getResult() == ServiceOrderResult.SUCCESSFULL
                        && to.getId().equals(e.getServiceOfferingVersionId()));
    }

    static boolean isAgent(JwtAuthenticationToken jwtAuthenticationToken) {
        return jwtAuthenticationToken.getAuthorities().stream()
                .anyMatch(a -> ROLE_SLM_AGENT.equals(a.getAuthority()));
    }

    /** Applies the {@link ServiceRolloutTargetCheck} beans; the first result that does not allow the target wins. */
    public ServiceRolloutTargetCheckResult check(ServiceRollout rollout, ServiceRolloutTarget target,
                                                 ServiceInstance instance) {
        ServiceRolloutTargetCheckResult warning = null;
        for (var check : this.targetChecks.orderedStream().toList()) {
            var result = check.check(rollout, target, instance);
            if (result == null) {
                continue;
            }
            if (result.decision() != ServiceRolloutTargetCheckResult.Decision.ALLOW) {
                return result;
            }
            if (result.message() != null && warning == null) {
                warning = result;
            }
        }
        return warning != null ? warning : ServiceRolloutTargetCheckResult.allow();
    }

    private static String tooManyTargets(int maxTargets, boolean agent) {
        return "A rollout can have at most " + maxTargets + " targets" + (agent ? " if created by an agent" : "");
    }

    ServiceOffering getOffering(UUID serviceOfferingId) {
        try {
            return this.serviceOfferingHandler.getServiceOfferingById(serviceOfferingId);
        } catch (ServiceOfferingNotFoundException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, e.getMessage());
        }
    }

    static String versionLabel(ServiceOffering offering, UUID versionId) {
        if (versionId == null) {
            return null;
        }
        return offering.hasVersionWithId(versionId).map(ServiceOfferingVersion::getVersion).orElse(null);
    }

    static boolean needsTargetVersion(ServiceRolloutMode mode) {
        return mode == ServiceRolloutMode.UPDATE_TO_VERSION || mode == ServiceRolloutMode.ROLLBACK_TO_VERSION;
    }

    private static void skip(ServiceRolloutTarget target, String message) {
        target.setState(ServiceRolloutTargetState.SKIPPED);
        target.setMessage(message);
    }

    private static ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
