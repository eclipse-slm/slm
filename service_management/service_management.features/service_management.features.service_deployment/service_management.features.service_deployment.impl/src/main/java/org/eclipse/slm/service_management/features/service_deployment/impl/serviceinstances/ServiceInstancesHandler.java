package org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances;

import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionValue;
import tools.jackson.core.JacksonException;

import org.eclipse.slm.service_management.features.service_deployment.api.deployment.VerificationState;
import org.eclipse.slm.common.access.AccessMode;
import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.service_management.features.service_deployment.api.dependencies.OfferingDependencyViolation;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedJobType;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedServiceJob;
import org.eclipse.slm.service_management.features.service_deployment.impl.gates.JobGateService;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.AvailableServiceInstanceVersionChange;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.AvailableServiceInstanceVersionChangeType;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.CapabilityServiceNotFoundException;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstance;
import org.eclipse.slm.service_management.features.service_deployment.impl.dependencies.OfferingDependencyChecker;
import org.eclipse.slm.service_management.features.service_deployment.impl.dependencies.OfferingDependencyViolationException;
import org.eclipse.slm.service_management.features.service_deployment.impl.deployment.ServiceOrderJpaRepository;
import org.eclipse.slm.service_management.features.service_deployment.impl.undeployment.ServiceUndeploymentHandler;
import org.eclipse.slm.service_management.features.service_deployment.impl.update.ServiceUpdateHandler;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOptionNotFoundException;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstanceRuntimeException;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions.ServiceOfferingVersionHandler;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersion;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrder;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrderResult;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrderType;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstanceHistoryEntry;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.InvalidServiceOfferingDefinitionException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.ServiceOfferingNotFoundException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.ServiceOfferingVersionNotFoundException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionWithCurrentValue;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstanceDetails;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstanceGroupNotFoundException;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstanceNotFoundException;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstanceUpdateException;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferings.ServiceOfferingHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

import javax.net.ssl.SSLException;
import java.util.*;
import java.util.stream.Collectors;

@Component
public class ServiceInstancesHandler {

    private final static Logger LOG = LoggerFactory.getLogger(ServiceInstancesHandler.class);

    private final ServiceUndeploymentHandler serviceUndeploymentHandler;

    private final ServiceUpdateHandler serviceUpdateHandler;

    private final ServiceOfferingVersionHandler serviceOfferingVersionHandler;

    private final ServiceOfferingHandler serviceOfferingHandler;

    private final ServiceOrderJpaRepository serviceOrderJpaRepository;

    private final ServiceInstancePersistence serviceInstancePersistence;

    private final ServiceInstanceGroupJpaRepository serviceInstanceGroupJpaRepository;

    private final JobGateService jobGateService;

    private final OfferingDependencyChecker offeringDependencyChecker;

    public ServiceInstancesHandler(ServiceUndeploymentHandler serviceUndeploymentHandler,
                                   ServiceUpdateHandler serviceUpdateHandler, ServiceOfferingVersionHandler serviceOfferingVersionHandler,
                                   ServiceOfferingHandler serviceOfferingHandler, ServiceOrderJpaRepository serviceOrderJpaRepository, ServiceInstancePersistence serviceInstancePersistence, ServiceInstanceGroupJpaRepository serviceInstanceGroupJpaRepository,
                                   JobGateService jobGateService, OfferingDependencyChecker offeringDependencyChecker) {
        this.serviceUndeploymentHandler = serviceUndeploymentHandler;
        this.serviceUpdateHandler = serviceUpdateHandler;
        this.serviceOfferingVersionHandler = serviceOfferingVersionHandler;
        this.serviceOfferingHandler = serviceOfferingHandler;
        this.serviceOrderJpaRepository = serviceOrderJpaRepository;
        this.serviceInstancePersistence = serviceInstancePersistence;
        this.serviceInstanceGroupJpaRepository = serviceInstanceGroupJpaRepository;
        this.jobGateService = jobGateService;
        this.offeringDependencyChecker = offeringDependencyChecker;
    }

    public List<ServiceInstance> getServiceInstancesOfUser(JwtAuthenticationToken jwtAuthenticationToken) {
        var userContext = UserContext.fromJwt(jwtAuthenticationToken);
        return this.serviceInstancePersistence.getAccessible(userContext);
    }

    /** The instances the user may access in the given mode, e.g. EXECUTE for those it may change. */
    public List<ServiceInstance> getServiceInstancesOfUser(JwtAuthenticationToken jwtAuthenticationToken, AccessMode mode) {
        return this.serviceInstancePersistence.getAccessible(UserContext.fromJwt(jwtAuthenticationToken), mode);
    }

    public ServiceInstance getServiceInstanceOfUser(UUID serviceInstanceId, JwtAuthenticationToken jwtAuthenticationToken)
            throws ServiceInstanceNotFoundException {
        return this.getServiceInstanceOfUser(serviceInstanceId, jwtAuthenticationToken, AccessMode.READ);
    }

    /** The instance if the user may access it in the given mode (see {@link ServiceInstancePersistence#getById(UUID, UserContext, AccessMode)}). */
    public ServiceInstance getServiceInstanceOfUser(UUID serviceInstanceId, JwtAuthenticationToken jwtAuthenticationToken,
                                                    AccessMode mode) throws ServiceInstanceNotFoundException {
        var userContext = UserContext.fromJwt(jwtAuthenticationToken);
        return this.serviceInstancePersistence.getById(serviceInstanceId, userContext, mode)
                .orElseThrow(() -> new ServiceInstanceNotFoundException(serviceInstanceId));
    }

    /** @return the job waiting for the production window, or empty if the undeployment job was started */
    public Optional<GatedServiceJob> deleteServiceInstanceOfUser(UUID serviceInstanceId, JwtAuthenticationToken jwtAuthenticationToken)
            throws ServiceInstanceNotFoundException, ServiceOfferingNotFoundException, ServiceOfferingVersionNotFoundException, SSLException, CapabilityServiceNotFoundException {
        return this.deleteServiceInstanceOfUser(serviceInstanceId, null, null, jwtAuthenticationToken);
    }

    /** As above; {@code onBehalfOf} and {@code changeRequestId} are recorded in the change log of the instance. */
    public Optional<GatedServiceJob> deleteServiceInstanceOfUser(UUID serviceInstanceId, String onBehalfOf, UUID changeRequestId,
                                            JwtAuthenticationToken jwtAuthenticationToken)
            throws ServiceInstanceNotFoundException, ServiceOfferingNotFoundException, ServiceOfferingVersionNotFoundException, SSLException, CapabilityServiceNotFoundException {

        // EXECUTE: the undeployment runs as a job (also as system for an approved change request)
        var serviceInstance = this.getServiceInstanceOfUser(serviceInstanceId, jwtAuthenticationToken, AccessMode.EXECUTE);
        // Before the job is gated, so a violating undeployment never waits for the production window (the
        // GatedJobRunner checks again when it starts the job)
        this.offeringDependencyChecker.checkRemovalAndEnforce(serviceInstance,
                UserContext.fromJwt(jwtAuthenticationToken));
        var gated = this.jobGateService.gate(GatedJobType.UNDEPLOY, serviceInstance.getResourceId(), serviceInstanceId,
                onBehalfOf, changeRequestId, jwtAuthenticationToken, job -> {
                    job.setServiceOfferingId(serviceInstance.getServiceOfferingId());
                    job.setServiceOfferingVersionId(serviceInstance.getServiceOfferingVersionId());
                });
        if (gated.isPresent()) {
            return gated;
        }
        this.serviceUndeploymentHandler.deleteService(jwtAuthenticationToken, serviceInstance, onBehalfOf,
                changeRequestId);
        return Optional.empty();
    }

    public List<AvailableServiceInstanceVersionChange> getAvailableVersionChangesForServiceInstance(
            UUID serviceInstanceId,
            JwtAuthenticationToken jwtAuthenticationToken)
            throws ServiceInstanceNotFoundException,
            ServiceOfferingNotFoundException {
        var serviceInstance = this.getServiceInstanceOfUser(serviceInstanceId, jwtAuthenticationToken);
        var serviceOffering = serviceOfferingHandler.getServiceOfferingById(serviceInstance.getServiceOfferingId());

        Optional<ServiceOfferingVersion> currentServiceOfferingVersionOptional;
        var availableServiceInstanceVersionChanges = new ArrayList<AvailableServiceInstanceVersionChange>();
        if ((currentServiceOfferingVersionOptional
                = serviceOffering.hasVersionWithId(serviceInstance.getServiceOfferingVersionId())).isPresent()) {
            var currentServiceOfferingVersion = currentServiceOfferingVersionOptional.get();

            for (var serviceOfferingVersion : serviceOffering.getVersions()) {
                AvailableServiceInstanceVersionChange availableServiceInstanceVersionChange;
                if (serviceOfferingVersion.getCreated().after(currentServiceOfferingVersion.getCreated())) {
                    availableServiceInstanceVersionChange = new AvailableServiceInstanceVersionChange(
                            serviceOfferingVersion.getId(), serviceOfferingVersion.getVersion(),
                            serviceOfferingVersion.getCreated(), AvailableServiceInstanceVersionChangeType.UP);
                    availableServiceInstanceVersionChanges.add(availableServiceInstanceVersionChange);
                }
                else if (serviceOfferingVersion.getCreated().before(currentServiceOfferingVersion.getCreated())) {
                    availableServiceInstanceVersionChange = new AvailableServiceInstanceVersionChange(
                            serviceOfferingVersion.getId(), serviceOfferingVersion.getVersion(),
                            serviceOfferingVersion.getCreated(), AvailableServiceInstanceVersionChangeType.DOWN);
                    availableServiceInstanceVersionChanges.add(availableServiceInstanceVersionChange);
                }

            }
        }

        availableServiceInstanceVersionChanges
                .sort(Comparator.comparing(AvailableServiceInstanceVersionChange::getVersionDate).reversed());

        return availableServiceInstanceVersionChanges;
    }

    public Optional<GatedServiceJob> updateServiceInstanceToVersion(UUID serviceInstanceId, UUID targetServiceOfferingVersionId,
                                               JwtAuthenticationToken jwtAuthenticationToken)
            throws ServiceInstanceNotFoundException, ServiceOfferingNotFoundException, ServiceInstanceUpdateException, SSLException,
            JacksonException, ServiceOptionNotFoundException,  InvalidServiceOfferingDefinitionException, CapabilityServiceNotFoundException {
        return this.updateServiceInstanceToVersion(serviceInstanceId, targetServiceOfferingVersionId, null, jwtAuthenticationToken);
    }

    /** @param reason optional free text recorded in the history of the instance */
    public Optional<GatedServiceJob> updateServiceInstanceToVersion(UUID serviceInstanceId, UUID targetServiceOfferingVersionId, String reason,
                                               JwtAuthenticationToken jwtAuthenticationToken)
            throws ServiceInstanceNotFoundException, ServiceOfferingNotFoundException, ServiceInstanceUpdateException, SSLException,
            JacksonException, ServiceOptionNotFoundException,  InvalidServiceOfferingDefinitionException, CapabilityServiceNotFoundException {
        return this.updateServiceInstanceToVersion(serviceInstanceId, targetServiceOfferingVersionId, reason, null, null,
                jwtAuthenticationToken);
    }

    /**
     * Single entry of every update of an instance (REST, change request execution, rollouts). The dependencies between
     * service offerings are checked before the job is started or waits for the production window (see
     * {@link #checkDependencies}).
     *
     * @param onBehalfOf      subject of the user whose rights were checked at decision time when {@code jwt} is the
     *                        system token, else null
     * @param changeRequestId change request that authorised the update, or null
     * @throws OfferingDependencyViolationException 409 if a dependency would be violated and enforcement is ENFORCE
     */
    public Optional<GatedServiceJob> updateServiceInstanceToVersion(UUID serviceInstanceId, UUID targetServiceOfferingVersionId, String reason,
                                               String onBehalfOf, UUID changeRequestId,
                                               JwtAuthenticationToken jwtAuthenticationToken)
            throws ServiceInstanceNotFoundException, ServiceOfferingNotFoundException, ServiceInstanceUpdateException, SSLException,
            JacksonException, ServiceOptionNotFoundException,  InvalidServiceOfferingDefinitionException, CapabilityServiceNotFoundException {
        return this.updateServiceInstanceToVersion(serviceInstanceId, targetServiceOfferingVersionId, null, reason,
                onBehalfOf, changeRequestId, jwtAuthenticationToken);
    }

    /**
     * As above, with new values of service options (null or empty: all options keep their value). The target version may
     * be the current one, then only the options change.
     */
    public Optional<GatedServiceJob> updateServiceInstanceToVersion(UUID serviceInstanceId, UUID targetServiceOfferingVersionId,
                                               List<ServiceOptionValue> optionValues, String reason,
                                               String onBehalfOf, UUID changeRequestId,
                                               JwtAuthenticationToken jwtAuthenticationToken)
            throws ServiceInstanceNotFoundException, ServiceOfferingNotFoundException, ServiceInstanceUpdateException, SSLException,
            JacksonException, ServiceOptionNotFoundException,  InvalidServiceOfferingDefinitionException, CapabilityServiceNotFoundException {
        var serviceInstance = this.getServiceInstanceOfUser(serviceInstanceId, jwtAuthenticationToken, AccessMode.EXECUTE);
        var serviceOffering = serviceOfferingHandler.getServiceOfferingById(serviceInstance.getServiceOfferingId());

        Optional<ServiceOfferingVersion> currentServiceOfferingVersionOptional;
        if ((currentServiceOfferingVersionOptional
                = serviceOffering.hasVersionWithId(targetServiceOfferingVersionId)).isPresent()) {
            var targetVersion = currentServiceOfferingVersionOptional.get();
            ServiceUpdateHandler.requireChangeableOptions(targetVersion, optionValues);
            this.checkDependencies(serviceInstance, targetVersion, jwtAuthenticationToken);
            var gated = this.jobGateService.gate(GatedJobType.UPDATE, serviceInstance.getResourceId(), serviceInstanceId,
                    onBehalfOf, changeRequestId, jwtAuthenticationToken, job -> {
                        job.setServiceOfferingId(serviceInstance.getServiceOfferingId());
                        job.setServiceOfferingVersionId(targetVersion.getId());
                        job.setServiceOptionValues(optionValues == null ? null : new ArrayList<>(optionValues));
                        job.setReason(reason);
                    });
            if (gated.isPresent()) {
                return gated;
            }
            serviceUpdateHandler.updateServiceInstance(jwtAuthenticationToken, serviceInstance, targetVersion,
                    ServiceOrderType.UPDATE, reason, onBehalfOf, changeRequestId, optionValues);
            return Optional.empty();
        }
        else {
            throw new ServiceInstanceUpdateException("Service offering '" + serviceOffering.getId() +"' has no version " +
                    "with id '" + targetServiceOfferingVersionId + "'");
        }
    }

    /**
     * The dependency check an undeployment of the instance runs ({@link OfferingDependencyChecker#checkRemoval}),
     * without enforcing it, e.g. to warn in the UI first.
     */
    public List<OfferingDependencyViolation> checkRemovalDependencies(UUID serviceInstanceId,
                                                                      JwtAuthenticationToken jwtAuthenticationToken)
            throws ServiceInstanceNotFoundException {
        var serviceInstance = this.getServiceInstanceOfUser(serviceInstanceId, jwtAuthenticationToken);
        return this.offeringDependencyChecker.checkRemoval(serviceInstance, UserContext.fromJwt(jwtAuthenticationToken));
    }

    /**
     * The dependency check an update or rollback of the instance to {@code targetServiceOfferingVersionId} runs
     * ({@link OfferingDependencyChecker#checkVersionChange}), without enforcing it, e.g. to warn in the UI first.
     */
    public List<OfferingDependencyViolation> checkVersionChangeDependencies(UUID serviceInstanceId,
                                                                            UUID targetServiceOfferingVersionId,
                                                                            JwtAuthenticationToken jwtAuthenticationToken)
            throws ServiceInstanceNotFoundException, ServiceOfferingNotFoundException,
            ServiceOfferingVersionNotFoundException {
        var serviceInstance = this.getServiceInstanceOfUser(serviceInstanceId, jwtAuthenticationToken);
        var serviceOffering = serviceOfferingHandler.getServiceOfferingById(serviceInstance.getServiceOfferingId());
        var targetVersion = serviceOffering.hasVersionWithId(targetServiceOfferingVersionId)
                .orElseThrow(() -> new ServiceOfferingVersionNotFoundException(targetServiceOfferingVersionId));
        return this.offeringDependencyChecker.checkVersionChange(serviceInstance, targetVersion,
                UserContext.fromJwt(jwtAuthenticationToken));
    }

    /**
     * History of an instance: every deployment, update and rollback (also failed ones), newest first. Orders created
     * before the history existed have no version or type.
     */
    public List<ServiceInstanceHistoryEntry> getHistoryOfServiceInstance(UUID serviceInstanceId,
                                                                         JwtAuthenticationToken jwtAuthenticationToken)
            throws ServiceInstanceNotFoundException, ServiceOfferingNotFoundException {
        var serviceInstance = this.getServiceInstanceOfUser(serviceInstanceId, jwtAuthenticationToken);
        var serviceOffering = serviceOfferingHandler.getServiceOfferingById(serviceInstance.getServiceOfferingId());
        var orders = this.getOrdersOfServiceInstance(serviceInstanceId).stream()
                .sorted(Comparator.comparing(ServiceOrder::getCreated).reversed())
                .toList();
        var currentOrderId = orders.stream()
                .filter(o -> o.getServiceOrderResult() == ServiceOrderResult.SUCCESSFULL)
                .findFirst().map(ServiceOrder::getId).orElse(null);

        var rollbackTarget = defaultRollbackTarget(orders).orElse(null);
        var rollbackTargetOrderId = rollbackTarget == null ? null : orders.stream()
                .filter(o -> o.getServiceOrderResult() == ServiceOrderResult.SUCCESSFULL
                        && rollbackTarget.equals(o.getServiceOfferingVersionId()))
                .findFirst().map(ServiceOrder::getId).orElse(null);

        return orders.stream().map(o -> {
            String version = o.getServiceOfferingVersionId() == null ? null
                    : serviceOffering.hasVersionWithId(o.getServiceOfferingVersionId())
                            .map(ServiceOfferingVersion::getVersion).orElse(null);
            return new ServiceInstanceHistoryEntry(o.getId(), o.getCreated(), o.getType(),
                    o.getServiceOfferingVersionId(), version, o.getServiceOrderResult(), o.getTriggeredBy(),
                    o.getReason(), o.getAnsibleJobId(), o.getId().equals(currentOrderId),
                    o.getId().equals(rollbackTargetOrderId), o.getVerificationState());
        }).toList();
    }

    /**
     * Rolls the instance back: to the given version, or (null) to the most recent successfully deployed version that
     * differs from the current one. Runs as update job with type {@link ServiceOrderType#ROLLBACK}.
     */
    public Optional<GatedServiceJob> rollbackServiceInstance(UUID serviceInstanceId, UUID targetServiceOfferingVersionId, String reason,
                                        JwtAuthenticationToken jwtAuthenticationToken)
            throws ServiceInstanceNotFoundException, ServiceOfferingNotFoundException, ServiceInstanceUpdateException,
            JacksonException, ServiceOptionNotFoundException, InvalidServiceOfferingDefinitionException,
            CapabilityServiceNotFoundException {
        return this.rollbackServiceInstance(serviceInstanceId, targetServiceOfferingVersionId, reason, null, null,
                jwtAuthenticationToken);
    }

    /**
     * As above; {@code onBehalfOf} and {@code changeRequestId} are recorded on the order (see ServiceOrder). Single
     * entry of every rollback requested by a user, a change request or a rollout; checks the dependencies between
     * service offerings like an update ({@link #checkDependencies}).
     *
     * @throws OfferingDependencyViolationException 409 if a dependency would be violated and enforcement is ENFORCE
     */
    public Optional<GatedServiceJob> rollbackServiceInstance(UUID serviceInstanceId, UUID targetServiceOfferingVersionId, String reason,
                                        String onBehalfOf, UUID changeRequestId,
                                        JwtAuthenticationToken jwtAuthenticationToken)
            throws ServiceInstanceNotFoundException, ServiceOfferingNotFoundException, ServiceInstanceUpdateException,
            JacksonException, ServiceOptionNotFoundException, InvalidServiceOfferingDefinitionException,
            CapabilityServiceNotFoundException {
        var serviceInstance = this.getServiceInstanceOfUser(serviceInstanceId, jwtAuthenticationToken, AccessMode.EXECUTE);
        var serviceOffering = serviceOfferingHandler.getServiceOfferingById(serviceInstance.getServiceOfferingId());

        var targetVersionId = targetServiceOfferingVersionId;
        if (targetVersionId == null) {
            targetVersionId = defaultRollbackTarget(this.getOrdersOfServiceInstance(serviceInstanceId))
                    .orElseThrow(() -> new ServiceInstanceUpdateException("Service instance '" + serviceInstanceId
                            + "' has no previous version to roll back to"));
        }
        var targetVersion = serviceOffering.hasVersionWithId(targetVersionId)
                .orElseThrow(() -> new ServiceInstanceUpdateException("Service offering '" + serviceOffering.getId()
                        + "' has no version with id '" + targetServiceOfferingVersionId + "'"));
        // A rollback needs no approval, so it may only restore what the instance has run before
        var blocked = rollbackBlockedReason(this.getOrdersOfServiceInstance(serviceInstanceId), targetVersion);
        if (blocked.isPresent()) {
            throw new ServiceInstanceUpdateException("Service instance '" + serviceInstanceId + "': " + blocked.get()
                    + ", use an update instead of a rollback");
        }
        this.checkDependencies(serviceInstance, targetVersion, jwtAuthenticationToken);
        var gated = this.jobGateService.gate(GatedJobType.ROLLBACK, serviceInstance.getResourceId(), serviceInstanceId,
                onBehalfOf, changeRequestId, jwtAuthenticationToken, job -> {
                    job.setServiceOfferingId(serviceInstance.getServiceOfferingId());
                    job.setServiceOfferingVersionId(targetVersion.getId());
                    job.setReason(reason);
                });
        if (gated.isPresent()) {
            return gated;
        }
        serviceUpdateHandler.updateServiceInstance(jwtAuthenticationToken, serviceInstance, targetVersion,
                ServiceOrderType.ROLLBACK, reason, onBehalfOf, changeRequestId);
        return Optional.empty();
    }

    /**
     * Dependencies between service offerings for a change of the instance to {@code targetVersion}, in both
     * directions ({@link OfferingDependencyChecker#checkVersionChange}): with enforcement ENFORCE a violation rejects
     * the update / rollback with HTTP 409, with WARN it is logged, as for ordering. Runs before the job is gated, so a
     * violating job never waits for the production window; the {@code GatedJobRunner} checks again when it starts the
     * job.
     */
    private void checkDependencies(ServiceInstance serviceInstance, ServiceOfferingVersion targetVersion,
                                   JwtAuthenticationToken jwtAuthenticationToken) {
        this.enforceVersionChangeDependencies(serviceInstance, targetVersion, jwtAuthenticationToken);
    }

    /**
     * The dependency check of an update or rollback with the configured enforcement (409 with ENFORCE, log with WARN),
     * e.g. when a change request for it is proposed, so that it is not rejected only when it is executed.
     */
    public void enforceVersionChangeDependencies(ServiceInstance serviceInstance, ServiceOfferingVersion targetVersion,
                                                 JwtAuthenticationToken jwtAuthenticationToken) {
        this.offeringDependencyChecker.checkVersionChangeAndEnforce(serviceInstance, targetVersion,
                UserContext.fromJwt(jwtAuthenticationToken));
    }

    /** The dependency check of an undeployment with the configured enforcement, see above. */
    public void enforceRemovalDependencies(ServiceInstance serviceInstance, JwtAuthenticationToken jwtAuthenticationToken) {
        this.offeringDependencyChecker.checkRemovalAndEnforce(serviceInstance,
                UserContext.fromJwt(jwtAuthenticationToken));
    }

    /**
     * Why a rollback without approval to {@code target} is not allowed, empty if it is: the instance must have run
     * successfully on that version, the verification of that run must not have failed, and the content of the version
     * must still be what was installed then (hash of the order, see {@link ServiceOrder#getContentHash()}).
     */
    public static Optional<String> rollbackBlockedReason(List<ServiceOrder> orders, ServiceOfferingVersion target) {
        var ranBefore = orders.stream()
                .filter(o -> o.getServiceOrderResult() == ServiceOrderResult.SUCCESSFULL
                        && target.getId().equals(o.getServiceOfferingVersionId()))
                .sorted(Comparator.comparing(ServiceOrder::getCreated).reversed())
                .toList();
        if (ranBefore.isEmpty()) {
            return Optional.of("it never ran on version '" + target.getId() + "'");
        }
        var verified = ranBefore.stream()
                .filter(o -> o.getVerificationState() != VerificationState.FAILED).findFirst();
        if (verified.isEmpty()) {
            return Optional.of("its run on version '" + target.getId() + "' failed the post-deployment check");
        }
        var hash = verified.get().getContentHash();
        if (hash == null || !hash.equals(target.getContentHash())) {
            return Optional.of("version '" + target.getId() + "' has changed since the instance ran on it");
        }
        return Optional.empty();
    }

    /**
     * Version the instance ran on before its current one, with stack semantics: successful deployments and updates
     * push their version, a rollback pops back to its target. So after v1 -> v2 -> rollback to v1 there is no previous
     * version left (the default never flips back to the version that was just rolled back).
     */
    public static Optional<UUID> defaultRollbackTarget(List<ServiceOrder> orders) {
        var stack = new ArrayList<UUID>();
        orders.stream()
                .filter(o -> o.getServiceOrderResult() == ServiceOrderResult.SUCCESSFULL
                        && o.getServiceOfferingVersionId() != null)
                .sorted(Comparator.comparing(ServiceOrder::getCreated))
                .forEach(o -> {
                    var versionId = o.getServiceOfferingVersionId();
                    if (o.getType() == ServiceOrderType.ROLLBACK && stack.contains(versionId)) {
                        while (!stack.get(stack.size() - 1).equals(versionId)) {
                            stack.remove(stack.size() - 1);
                        }
                    } else if (stack.isEmpty() || !stack.get(stack.size() - 1).equals(versionId)) {
                        stack.add(versionId);
                    }
                });
        return stack.size() >= 2 ? Optional.of(stack.get(stack.size() - 2)) : Optional.empty();
    }

    public List<ServiceOrder> getOrdersOfServiceInstance(UUID serviceInstanceId, JwtAuthenticationToken jwtAuthenticationToken)
            throws ServiceInstanceNotFoundException {
        this.getServiceInstanceOfUser(serviceInstanceId, jwtAuthenticationToken);
        return this.getOrdersOfServiceInstance(serviceInstanceId);
    }

    private List<ServiceOrder> getOrdersOfServiceInstance(UUID serviceInstanceId) {
        var orders = this.serviceOrderJpaRepository.findByServiceInstanceId(serviceInstanceId);
        return orders;
    }

    /**
     * The newest update to this version, on any instance, whose post-deployment check ended PASSED or FAILED. Only
     * runs that tell something about the change count: the version had the same content as now, and the given options
     * had the given values (as text).
     */
    public Optional<ServiceOrder> getLatestVerifiedOrder(ServiceOfferingVersion version, Map<String, String> optionValues) {
        if (version.getContentHash() == null) {
            return Optional.empty();
        }
        return this.serviceOrderJpaRepository.findByServiceOfferingVersionIdAndContentHashAndVerificationStateIn(
                        version.getId(), version.getContentHash(), List.of(VerificationState.PASSED, VerificationState.FAILED))
                .stream()
                .filter(o -> optionValues.entrySet().stream().allMatch(expected -> o.getServiceOptionValues().stream()
                        .anyMatch(v -> v.getServiceOptionId().equals(expected.getKey())
                                && String.valueOf(v.getValue()).equals(expected.getValue()))))
                .max(Comparator.comparing(ServiceOrder::getCreated));
    }

    /** Option values installed on the instance: those of its last successful order, by option id. */
    public Map<String, Object> getInstalledOptionValues(UUID serviceInstanceId) {
        var result = new LinkedHashMap<String, Object>();
        this.getOrdersOfServiceInstance(serviceInstanceId).stream()
                .filter(o -> o.getServiceOrderResult() == ServiceOrderResult.SUCCESSFULL)
                .max(Comparator.comparing(ServiceOrder::getCreated))
                .ifPresent(o -> o.getServiceOptionValues().forEach(v -> result.put(v.getServiceOptionId(), v.getValue())));
        return result;
    }

    public ServiceInstanceDetails getServiceInstanceDetails(JwtAuthenticationToken jwtAuthenticationToken, UUID serviceInstanceId)
            throws ServiceInstanceNotFoundException, ServiceOfferingNotFoundException, ServiceOfferingVersionNotFoundException, ServiceInstanceRuntimeException {

        var serviceInstance = this.getServiceInstanceOfUser(serviceInstanceId, jwtAuthenticationToken);
        var orders = this.getOrdersOfServiceInstance(serviceInstanceId);
        orders = orders.stream()
                .sorted(Comparator.comparing(ServiceOrder::getCreated))
                .collect(Collectors.toList());
        if (orders.isEmpty()) {
            throw new ServiceInstanceRuntimeException("Service instance '" + serviceInstanceId + "' has no orders, cannot determine details");
        }
        var firstOrder = orders.get(0);
        var lastOrder = orders.get(orders.size() - 1);

        var serviceOptionWithValues = new ArrayList<ServiceOptionWithCurrentValue>();
        var serviceOfferingVersion = this.serviceOfferingVersionHandler
                .getServiceOfferingVersionById(serviceInstance.getServiceOfferingId(), serviceInstance.getServiceOfferingVersionId());
        for (var serviceOptionValue : lastOrder.getServiceOptionValues()) {
            for (var serviceOptionCategory : serviceOfferingVersion.getServiceOptionCategories()) {
                var serviceOptionOptional = serviceOptionCategory.getServiceOptions().stream()
                        .filter(so -> so.getId().equals(serviceOptionValue.getServiceOptionId())).findAny();
                if (serviceOptionOptional.isPresent()) {
                    serviceOptionWithValues.add(new ServiceOptionWithCurrentValue(serviceOptionOptional.get(), serviceOptionValue.getValue()));
                }
            }
        }

        var details = new ServiceInstanceDetails(
                serviceInstanceId,
                serviceInstance.getServiceOfferingId(),
                serviceInstance.getServiceOfferingVersionId(),
                firstOrder.getCreated(),
                lastOrder.getCreated(),
                serviceInstance.getTags(),
                serviceInstance.getGroupIds(),
                serviceInstance.getMetaData(),
                serviceOptionWithValues,
                lastOrder.getDeploymentCapabilityServiceId(),
                orders);

        return details;
    }

    public void setGroupsForServiceInstance(JwtAuthenticationToken jwtAuthenticationToken, List<UUID> groupIds, UUID serviceInstanceId)
            throws ServiceInstanceNotFoundException, ServiceInstanceGroupNotFoundException {
        var serviceInstance = this.getServiceInstanceOfUser(serviceInstanceId, jwtAuthenticationToken, AccessMode.WRITE);

        for (var groupId : groupIds) {
            var optionalGroup = serviceInstanceGroupJpaRepository.findById(groupId);
            if (optionalGroup.isEmpty()) {
                throw new ServiceInstanceGroupNotFoundException(groupId);
            }
        }
        serviceInstance.setGroupIds(groupIds);

        this.serviceInstancePersistence.update(serviceInstance);
    }
}

