package org.eclipse.slm.service_management.features.service_rollouts.impl;

import org.eclipse.slm.common.utils.keycloak.KeycloakTokenUtil;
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

    private final ServiceInstancesHandler serviceInstancesHandler;

    private final ServiceOfferingHandler serviceOfferingHandler;

    private final ServiceRolloutJpaRepository serviceRolloutJpaRepository;

    private final ObjectProvider<ServiceRolloutTargetCheck> targetChecks;

    /** Upper bound of {@code maxParallel}. */
    private final int maxParallelLimit;

    /** Upper bound of the targets of a rollout (explicit instance ids, or all selected instances). */
    private final int maxTargets;

    public ServiceRolloutPlanner(ServiceInstancesHandler serviceInstancesHandler,
                                 ServiceOfferingHandler serviceOfferingHandler,
                                 ServiceRolloutJpaRepository serviceRolloutJpaRepository,
                                 ObjectProvider<ServiceRolloutTargetCheck> targetChecks,
                                 @Value("${service-management.rollouts.max-parallel:20}") int maxParallelLimit,
                                 @Value("${service-management.rollouts.max-targets:1000}") int maxTargets) {
        this.serviceInstancesHandler = serviceInstancesHandler;
        this.serviceOfferingHandler = serviceOfferingHandler;
        this.serviceRolloutJpaRepository = serviceRolloutJpaRepository;
        this.targetChecks = targetChecks;
        this.maxParallelLimit = maxParallelLimit;
        this.maxTargets = maxTargets;
    }

    /**
     * A new (not stored) rollout in state {@link ServiceRolloutState#PENDING} with its targets: {@code PENDING} or
     * {@code SKIPPED} with the reason in the message.
     *
     * @throws ResponseStatusException 400 for an invalid request (also more than the configured maximum of targets or
     *                                 of {@code maxParallel}), 404 if the offering or a selected instance does not
     *                                 exist or the user has no access to the instance
     */
    public ServiceRollout plan(ServiceRolloutRequest request, JwtAuthenticationToken jwtAuthenticationToken) {
        if (request.getServiceOfferingId() == null || request.getMode() == null) {
            throw badRequest("serviceOfferingId and mode are required");
        }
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
                && new HashSet<>(request.getServiceInstanceIds()).size() > this.maxTargets) {
            throw badRequest(tooManyTargets());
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
        if (instances.size() > this.maxTargets) {
            throw badRequest(tooManyTargets() + " (" + instances.size() + " selected), select fewer instances or "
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

    private String tooManyTargets() {
        return "A rollout can have at most " + this.maxTargets + " targets";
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
