package org.eclipse.slm.service_management.features.service_rollouts.impl;

import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.common.utils.keycloak.KeycloakTokenUtil;
import org.eclipse.slm.service_management.features.service_deployment.api.dependencies.OfferingDependencyEnforcement;
import org.eclipse.slm.service_management.features.service_deployment.api.dependencies.OfferingDependencyViolation;
import org.eclipse.slm.service_management.features.service_deployment.impl.dependencies.OfferingDependencyChecker;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstance;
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
import org.eclipse.slm.service_management.features.change_requests.api.spi.AgentRecognizer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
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
import java.util.stream.Collectors;

/**
 * Resolves the targets of a rollout (preview and create) and, for the executor, the version a target is changed to.
 * The instances are selected with the user's JWT, so only instances the user can access are planned; the versions
 * come from the orders of each instance (no further access check needed, the executor runs as the SLM itself).
 */
@Component
public class ServiceRolloutPlanner {

    static final String MESSAGE_ALREADY_ON_VERSION = "Already on the target version";
    static final String MESSAGE_NO_PREVIOUS_VERSION = "No previous version to roll back to";
    static final String MESSAGE_IN_OTHER_ROLLOUT = "Part of another active rollout";
    static final String MESSAGE_ROLLBACK_BLOCKED = "A rollback (no approval needed) can only restore a version the "
            + "service instance ran on before with the same content, use an update instead: ";
    static final String MESSAGE_DEPENDENCIES_VIOLATED = "Would violate dependencies between service offerings: ";
    static final String MESSAGE_DEPENDENCIES_WARNING = "Warning, dependencies between service offerings not fulfilled "
            + "(enforcement WARN): ";

    /** Realm role of agents (automated callers): they may only roll back to the previous version, on few targets. */
    public static final String ROLE_SLM_AGENT = "ROLE_slm-agent";

    /**
     * Notion of agent of the change management (roles slm-agent and slm-device, service accounts, configured agent
     * clients), so that a rollout and its change request classify the caller the same way. Without it only the role
     * slm-agent counts.
     */
    private AgentRecognizer agentRecognizer;

    private final ServiceInstancesHandler serviceInstancesHandler;

    private final ServiceOfferingHandler serviceOfferingHandler;

    private final ServiceRolloutJpaRepository serviceRolloutJpaRepository;

    private final OfferingDependencyChecker offeringDependencyChecker;

    /** Upper bound of {@code maxParallel}. */
    private final int maxParallelLimit;

    /** Upper bound of the targets of a rollout (explicit instance ids, or all selected instances). */
    private final int maxTargets;

    /** Upper bound of the targets of a rollout created by a caller with the role {@code slm-agent}. */
    private final int agentMaxTargets;

    public ServiceRolloutPlanner(ServiceInstancesHandler serviceInstancesHandler,
                                 ServiceOfferingHandler serviceOfferingHandler,
                                 ServiceRolloutJpaRepository serviceRolloutJpaRepository,
                                 OfferingDependencyChecker offeringDependencyChecker,
                                 @Value("${service-management.rollouts.max-parallel:20}") int maxParallelLimit,
                                 @Value("${service-management.rollouts.max-targets:1000}") int maxTargets,
                                 @Value("${service-management.rollouts.agent-max-targets:10}") int agentMaxTargets) {
        this.serviceInstancesHandler = serviceInstancesHandler;
        this.serviceOfferingHandler = serviceOfferingHandler;
        this.serviceRolloutJpaRepository = serviceRolloutJpaRepository;
        this.offeringDependencyChecker = offeringDependencyChecker;
        this.maxParallelLimit = maxParallelLimit;
        this.maxTargets = maxTargets;
        this.agentMaxTargets = agentMaxTargets;
    }

    @Autowired(required = false)
    void setAgentRecognizer(AgentRecognizer agentRecognizer) {
        this.agentRecognizer = agentRecognizer;
    }

    /**
     * A new (not stored) rollout in state {@link ServiceRolloutState#PENDING} with its targets: {@code PENDING} or
     * {@code SKIPPED} with the reason in the message (also a target whose change would violate dependencies between
     * service offerings with enforcement ENFORCE, see {@link #checkDependencies}).
     *
     * @throws ResponseStatusException 400 for an invalid request (also more than the configured maximum of targets or
     *                                 of {@code maxParallel}), 403 if an agent asks
     *                                 for another mode than {@link ServiceRolloutMode#ROLLBACK_TO_PREVIOUS}, 404 if the offering or a selected instance does not
     *                                 exist or the user has no access to the instance
     */
    public ServiceRollout plan(ServiceRolloutRequest request, JwtAuthenticationToken jwtAuthenticationToken) {
        if (request.getServiceOfferingId() == null || request.getMode() == null) {
            throw badRequest("serviceOfferingId and mode are required");
        }
        var agent = isAgent(jwtAuthenticationToken);
        this.requireAllowedMode(request.getMode(), agent);
        var maxTargets = this.maxTargets(agent);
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
                List.of(ServiceRolloutState.PENDING_APPROVAL, ServiceRolloutState.PENDING, ServiceRolloutState.RUNNING,
                        ServiceRolloutState.PAUSED),
                List.of(ServiceRolloutTargetState.PENDING, ServiceRolloutTargetState.RUNNING,
                        ServiceRolloutTargetState.WAITING)));

        var userContext = UserContext.fromJwt(jwtAuthenticationToken);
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
            var to = this.resolveTargetVersion(rollout, instance, offering);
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
            var blocked = this.rollbackBlockedReason(rollout, instance, to.get());
            if (blocked.isPresent()) {
                skip(target, MESSAGE_ROLLBACK_BLOCKED + blocked.get());
                continue;
            }
            this.checkDependencies(target, instance, to.get(), userContext);
        }
        return rollout;
    }

    /**
     * The dependency check of the per-instance update / rollback ({@link OfferingDependencyChecker#checkVersionChange},
     * both directions) for one target, with the user's rights: with enforcement ENFORCE a violating target is skipped
     * with the violations as message (like the other targets the planner cannot change), with WARN it stays planned
     * and carries the warning. Each target is checked against the instances as they run now, not against the state
     * after the targets before it; the executor checks again right before each target starts.
     */
    private void checkDependencies(ServiceRolloutTarget target, ServiceInstance instance, ServiceOfferingVersion to,
                                   UserContext userContext) {
        var violations = this.offeringDependencyChecker.checkVersionChange(instance, to, userContext);
        if (violations.isEmpty()) {
            return;
        }
        var detail = violations.stream().map(OfferingDependencyViolation::message).collect(Collectors.joining("; "));
        if (this.offeringDependencyChecker.getEnforcement() == OfferingDependencyEnforcement.ENFORCE) {
            skip(target, ServiceRolloutExecutor.truncate(MESSAGE_DEPENDENCIES_VIOLATED + detail));
        } else {
            target.setMessage(ServiceRolloutExecutor.truncate(MESSAGE_DEPENDENCIES_WARNING + detail));
        }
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
     * {@link ServiceRolloutMode#ROLLBACK_TO_PREVIOUS} the version it ran on before its current one
     * ({@link ServiceInstancesHandler#defaultRollbackTarget}). Empty if there is no previous version.
     */
    public Optional<ServiceOfferingVersion> resolveTargetVersion(ServiceRollout rollout, ServiceInstance instance,
                                                                 ServiceOffering offering) {
        if (rollout.getMode() == ServiceRolloutMode.ROLLBACK_TO_PREVIOUS) {
            return ServiceInstancesHandler.defaultRollbackTarget(
                            this.serviceInstancesHandler.getOrdersOfServiceInstance(instance.getId()))
                    .flatMap(offering::hasVersionWithId);
        }
        return offering.hasVersionWithId(rollout.getTargetServiceOfferingVersionId());
    }

    /**
     * Rollbacks need no approval of their own, so the rollback modes may only restore a version the instance ran on
     * before with the same content (the rule of the per-instance rollback,
     * {@link ServiceInstancesHandler#rollbackBlockedReason}). Why the rollback to {@code to} is not allowed, empty if
     * it is or for updates.
     */
    public Optional<String> rollbackBlockedReason(ServiceRollout rollout, ServiceInstance instance,
                                                  ServiceOfferingVersion to) {
        if (rollout.getMode() == ServiceRolloutMode.UPDATE_TO_VERSION) {
            return Optional.empty();
        }
        return ServiceInstancesHandler.rollbackBlockedReason(
                this.serviceInstancesHandler.getOrdersOfServiceInstance(instance.getId()), to);
    }

    /**
     * Rules for agents ({@link #isAgent}, e.g. realm role {@code slm-agent}): only {@link ServiceRolloutMode#ROLLBACK_TO_PREVIOUS}, on at most
     * {@code agent-max-targets} targets. Checked when the rollout is planned and again when its change request is
     * created.
     */
    void requireAgentLimits(ServiceRolloutMode mode, int targets, boolean agent) {
        this.requireAllowedMode(mode, agent);
        var maxTargets = this.maxTargets(agent);
        if (targets > maxTargets) {
            throw badRequest(tooManyTargets(maxTargets, agent));
        }
    }

    private void requireAllowedMode(ServiceRolloutMode mode, boolean agent) {
        if (agent && mode != ServiceRolloutMode.ROLLBACK_TO_PREVIOUS) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Agents can only create rollouts with mode ROLLBACK_TO_PREVIOUS");
        }
    }

    private int maxTargets(boolean agent) {
        return agent ? Math.min(this.agentMaxTargets, this.maxTargets) : this.maxTargets;
    }

    /** Whether the caller is an agent in the sense of the change management ({@link AgentRecognizer}). */
    boolean isAgent(Authentication authentication) {
        if (this.agentRecognizer != null) {
            return this.agentRecognizer.isAgent(authentication);
        }
        return authentication.getAuthorities().stream().anyMatch(a -> ROLE_SLM_AGENT.equals(a.getAuthority()));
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
