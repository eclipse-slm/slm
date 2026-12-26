package org.eclipse.slm.service_management.features.service_deployment.impl.update;

import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.MaskedSecretWithoutValueException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.OfferingSecrets;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionValueType;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionValue;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOption;
import org.eclipse.slm.service_management.features.service_deployment.impl.jobs.RequestChannel;
import org.eclipse.slm.ansible_service.api.model.NamedSecretRef;
import org.eclipse.slm.service_management.features.service_deployment.impl.deployment.FileArchiveDeploymentVariables;
import tools.jackson.core.JacksonException;
import org.eclipse.slm.common.minio.client.MinioClient;
import org.eclipse.slm.ansible_service.api.messaging.AnsibleJobEventMessage;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus;
import org.eclipse.slm.common.utils.keycloak.KeycloakTokenUtil;
import org.eclipse.slm.resource_management.features.capabilities.model.DeploymentCapability;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.ActionType;
import org.eclipse.slm.resource_management.service.client.ResourceManagementClientFactory;
import org.eclipse.slm.service_management.features.service_deployment.api.update.UpdateJobRun;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.CapabilityServiceNotFoundException;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstance;
import org.eclipse.slm.service_management.features.service_deployment.api.events.ServiceInstanceEventType;
import org.eclipse.slm.service_management.features.service_deployment.impl.deployment.AbstractServiceDeploymentHandler;
import org.eclipse.slm.service_management.features.service_deployment.impl.deployment.ServiceOrderJpaRepository;
import org.eclipse.slm.service_management.features.service_deployment.api.deploymentdefinitions.dockercompose.DockerComposeFile;
import org.eclipse.slm.service_management.features.service_deployment.api.deploymentdefinitions.dockercompose.DockerComposeFileParser;
import org.eclipse.slm.service_management.features.service_deployment.impl.deployment.dockercontainer.DockerContainerServiceOfferingOrderUtil;
import org.eclipse.slm.service_management.features.service_deployment.impl.deployment.ServiceRepositorySecretRefs;
import org.eclipse.slm.service_management.features.service_deployment.impl.deployment.ServiceInstanceClientCredentialsIssuer;
import org.eclipse.slm.service_management.features.service_deployment.impl.jobs.ServiceJobRegistry;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstanceEventMessageSender;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancePersistence;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOptionNotFoundException;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrder;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrderType;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.VerificationState;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersion;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrderResult;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.InvalidServiceOfferingDefinitionException;
import org.apache.commons.lang3.NotImplementedException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

import java.util.*;
import java.util.stream.Collectors;

@Component
public class ServiceUpdateHandler extends AbstractServiceDeploymentHandler {

    private final static Logger LOG = LoggerFactory.getLogger(ServiceUpdateHandler.class);

    private final ServiceInstanceEventMessageSender serviceInstanceEventMessageSender;

    private final ServiceOrderJpaRepository serviceOrderJpaRepository;

    private final ServiceInstanceClientCredentialsIssuer serviceInstanceClientCredentialsIssuer;

    private final MinioClient minioClient;

    public ServiceUpdateHandler(ServiceJobRegistry serviceJobRegistry,
                                ResourceManagementClientFactory resourceManagementClientFactory,
                                ServiceOrderJpaRepository serviceOrderJpaRepository,
                                ServiceInstancePersistence serviceInstancePersistence,
                                ServiceInstanceEventMessageSender serviceInstanceEventMessageSender,
                                ServiceInstanceClientCredentialsIssuer serviceInstanceClientCredentialsIssuer,
                                MinioClient minioClient) {
        super(resourceManagementClientFactory, serviceInstancePersistence, serviceJobRegistry);
        this.minioClient = minioClient;
        this.serviceInstanceClientCredentialsIssuer = serviceInstanceClientCredentialsIssuer;
        this.serviceOrderJpaRepository = serviceOrderJpaRepository;
        this.serviceInstanceEventMessageSender = serviceInstanceEventMessageSender;
    }

    public UpdateJobRun updateServiceInstance(
            JwtAuthenticationToken jwtAuthenticationToken,
            ServiceInstance serviceInstance,
            ServiceOfferingVersion serviceOfferingVersion)
            throws JacksonException, ServiceOptionNotFoundException, InvalidServiceOfferingDefinitionException, CapabilityServiceNotFoundException {
        return this.updateServiceInstance(jwtAuthenticationToken, serviceInstance, serviceOfferingVersion,
                ServiceOrderType.UPDATE, null);
    }

    /**
     * @param type   {@link ServiceOrderType#UPDATE} or {@link ServiceOrderType#ROLLBACK}, recorded in the history
     * @param reason optional free text for the history
     */
    public UpdateJobRun updateServiceInstance(
            JwtAuthenticationToken jwtAuthenticationToken,
            ServiceInstance serviceInstance,
            ServiceOfferingVersion serviceOfferingVersion,
            ServiceOrderType type,
            String reason)
            throws JacksonException, ServiceOptionNotFoundException, InvalidServiceOfferingDefinitionException, CapabilityServiceNotFoundException {
        return this.updateServiceInstance(jwtAuthenticationToken, serviceInstance, serviceOfferingVersion, type, reason,
                null, null);
    }

    /** Update with the option values the instance has (see the overload with {@code optionValues}). */
    public UpdateJobRun updateServiceInstance(
            JwtAuthenticationToken jwtAuthenticationToken,
            ServiceInstance serviceInstance,
            ServiceOfferingVersion serviceOfferingVersion,
            ServiceOrderType type,
            String reason,
            String onBehalfOf,
            UUID changeRequestId)
            throws JacksonException, ServiceOptionNotFoundException, InvalidServiceOfferingDefinitionException, CapabilityServiceNotFoundException {
        return this.updateServiceInstance(jwtAuthenticationToken, serviceInstance, serviceOfferingVersion, type, reason,
                onBehalfOf, changeRequestId, null);
    }

    /**
     * @param onBehalfOf      subject of the user whose rights were checked at decision time, when the caller passes a
     *                        system token (time-shifted job, approved change request, automatic rollback); else null
     * @param changeRequestId change request that authorised the order, or null
     * @param optionValues    new values of service options, null or empty to keep all values; options not listed keep
     *                        their value (see {@link #requireChangeableOptions} for what may be changed)
     */
    public UpdateJobRun updateServiceInstance(
            JwtAuthenticationToken jwtAuthenticationToken,
            ServiceInstance serviceInstance,
            ServiceOfferingVersion serviceOfferingVersion,
            ServiceOrderType type,
            String reason,
            String onBehalfOf,
            UUID changeRequestId,
            List<ServiceOptionValue> optionValues)
            throws JacksonException, ServiceOptionNotFoundException, InvalidServiceOfferingDefinitionException, CapabilityServiceNotFoundException {

        requireChangeableOptions(serviceOfferingVersion, optionValues);
        var serviceOrders = serviceOrderJpaRepository.findByServiceInstanceId(serviceInstance.getId());
        var successfulServiceOrdersSortedDescendingCreated = serviceOrders.stream()
                .filter(so -> so.getServiceOrderResult().equals(ServiceOrderResult.SUCCESSFULL))
                .sorted(Comparator.comparing(ServiceOrder::getCreated).reversed())
                .collect(Collectors.toList());
        if (successfulServiceOrdersSortedDescendingCreated.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Service instance '" + serviceInstance.getId()
                    + "' has no successful order to take the service options from");
        }
        // Options belong to a version: take those of the last successful order on the target version if there is one
        // (rollback), otherwise those of the latest order. A rollback skips runs that failed their post-deployment
        // check: their option values may be what is rolled back.
        var ordersOnTargetVersion = successfulServiceOrdersSortedDescendingCreated.stream()
                .filter(so -> serviceOfferingVersion.getId().equals(so.getServiceOfferingVersionId()))
                .toList();
        var latestServiceOrder = ordersOnTargetVersion.stream()
                .filter(so -> type != ServiceOrderType.ROLLBACK || so.getVerificationState() != VerificationState.FAILED)
                .findFirst()
                .orElse(ordersOnTargetVersion.isEmpty() ? successfulServiceOrdersSortedDescendingCreated.get(0)
                        : ordersOnTargetVersion.get(0));

        // Own copies of the values: they are changed while the client secret is applied. The new order records what is
        // installed and is the base of the next update.
        var updateServiceOrder = new ServiceOrder();
        updateServiceOrder.setServiceInstanceId(latestServiceOrder.getServiceInstanceId());
        updateServiceOrder.setDeploymentCapabilityServiceId(latestServiceOrder.getDeploymentCapabilityServiceId());
        var currentOptionValues = valuesOfExistingOptions(serviceOfferingVersion, latestServiceOrder.getServiceOptionValues());
        updateServiceOrder.setServiceOptionValues(mergeOptionValues(currentOptionValues,
                withoutMasks(serviceOfferingVersion, currentOptionValues, optionValues)));

        var serviceHoster = this.getServiceHoster(jwtAuthenticationToken, latestServiceOrder.getDeploymentCapabilityServiceId());
        var deploymentCapability = (DeploymentCapability)serviceHoster.getCapabilityService().getCapability();

        switch (serviceOfferingVersion.getDeploymentType()) {
            case DOCKER_CONTAINER, DOCKER_COMPOSE, FILE_ARCHIVE -> { }
            default -> throw new NotImplementedException("Update for deployment type '" + serviceOfferingVersion.getDeploymentType() + "' not supported");
        }
        var ansibleAction = this.getAnsibleDeployCapabilityAction(ActionType.UPDATE, serviceHoster, jwtAuthenticationToken);
        var serviceName = serviceHoster.getCapabilityService().getServiceName();

        Map<String, Object> vars = new HashMap<>();
        vars.put("resource_id", serviceInstance.getResourceId().toString());
        vars.put("service_id", serviceInstance.getId().toString());
        vars.put("service_name", serviceName);
        Map<String, String> secretVars = new HashMap<>();
        List<NamedSecretRef> secretRefs;

        switch (serviceOfferingVersion.getDeploymentType()) {
            case DOCKER_CONTAINER:
            case DOCKER_COMPOSE: {
                // A new secret for the client of the instance, if the offering uses AAS_CLIENT_SECRET or
                // SLM_CLIENT_SECRET (issued with the service account of Service Management, also for jobs started
                // with the system token, e.g. an automatic rollback)
                DockerComposeFile deployableComposeFile;
                try (var clientSecret = this.serviceInstanceClientCredentialsIssuer.applyClientSecret(
                        serviceOfferingVersion, updateServiceOrder.getServiceOptionValues(), serviceInstance.getId())) {
                    deployableComposeFile = this.getDeployableComposeFile(serviceOfferingVersion, updateServiceOrder);
                    clientSecret.addSecretVarTo(secretVars);
                }
                // Service option values may contain secrets; they are part of the compose file (normal vars, visible
                // in the job request of the ansible_service). An issued client secret is only a secret var, the
                // compose file contains its placeholder.
                vars.put("docker_compose_file", deployableComposeFile);
                secretRefs = ServiceRepositorySecretRefs.of(serviceOfferingVersion);
            }
            break;

            case FILE_ARCHIVE: {
                // Same variables as the deployment, but of the target version (a rollback gets the artifact URL and
                // checksum of the older version, with a fresh pre-signed URL)
                try (var clientSecret = this.serviceInstanceClientCredentialsIssuer.applyClientSecret(
                        serviceOfferingVersion, updateServiceOrder.getServiceOptionValues(), serviceInstance.getId())) {
                    FileArchiveDeploymentVariables.add(this.minioClient, serviceOfferingVersion,
                            updateServiceOrder.getServiceOptionValues(), serviceInstance.getId(), serviceName, vars,
                            secretVars, clientSecret.optionIds());
                    clientSecret.addSecretVarTo(secretVars);
                }
                // The core values win over offering variables of the same name
                vars.put("resource_id", serviceInstance.getResourceId().toString());
                vars.put("service_id", serviceInstance.getId().toString());
                vars.put("service_name", serviceName);
                secretRefs = List.of();
            }
            break;

            default:
                throw new NotImplementedException("Update for deployment type '" + serviceOfferingVersion.getDeploymentType() + "' not supported");
        }

        updateServiceOrder.setServiceOfferingVersionId(serviceOfferingVersion.getId());
        updateServiceOrder.setContentHash(serviceOfferingVersion.getContentHash());
        updateServiceOrder.setType(type);
        updateServiceOrder.setTriggeredBy(KeycloakTokenUtil.getUserUuid(jwtAuthenticationToken));
        updateServiceOrder.setReason(reason);
        updateServiceOrder.setOnBehalfOf(onBehalfOf);
        updateServiceOrder.setChangeRequestId(changeRequestId);
        updateServiceOrder.setRequestedVia(RequestChannel.of(jwtAuthenticationToken));
        var updateJobRun = new UpdateJobRun(
                KeycloakTokenUtil.getUserUuid(jwtAuthenticationToken), serviceInstance.getId(),
                updateServiceOrder, serviceInstance.getResourceId(), serviceOfferingVersion);
        // Before the job starts: a check result arriving between start and abort must not roll back while the new job runs
        this.serviceOrderJpaRepository.abortPendingVerification(serviceInstance.getId());
        this.runAnsibleCapabilityAction(KeycloakTokenUtil.getToken(jwtAuthenticationToken), ansibleAction,
                serviceInstance.getResourceId(), serviceName, vars, secretRefs, secretVars, updateJobRun);

        return updateJobRun;
    }

    /**
     * Only editable options of the version can get a new value. System and deployment variables are resolved by the SLM
     * when the instance is deployed and stay as they are.
     *
     * @throws ResponseStatusException 400 for an unknown or fixed option, a missing value or an option listed twice
     */
    public static void requireChangeableOptions(ServiceOfferingVersion version, List<ServiceOptionValue> optionValues) {
        if (optionValues == null || optionValues.isEmpty()) {
            return;
        }
        var changeable = version.getServiceOptionCategories().stream()
                .flatMap(category -> category.getServiceOptions().stream())
                .filter(option -> option.getEditable()
                        && option.getValueType() != ServiceOptionValueType.SYSTEM_VARIABLE
                        && option.getValueType() != ServiceOptionValueType.DEPLOYMENT_VARIABLE)
                .map(ServiceOption::getId)
                .collect(Collectors.toSet());
        var seen = new HashSet<String>();
        for (var optionValue : optionValues) {
            var id = optionValue.getServiceOptionId();
            if (!changeable.contains(id)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Service option '" + id
                        + "' does not exist in version '" + version.getVersion() + "' or cannot be changed");
            }
            if (!seen.add(id)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Service option '" + id
                        + "' is listed more than once");
            }
        }
    }

    /** The values of the options the version has: the target version of an update may have dropped options. */
    static List<ServiceOptionValue> valuesOfExistingOptions(ServiceOfferingVersion version, List<ServiceOptionValue> values) {
        if (values == null) {
            return List.of();
        }
        var existing = version.getServiceOptionCategories().stream()
                .flatMap(category -> category.getServiceOptions().stream())
                .map(ServiceOption::getId)
                .collect(Collectors.toSet());
        return values.stream().filter(value -> existing.contains(value.getServiceOptionId())).toList();
    }

    /** A mask sent back for a secret option keeps its current value; without one the default value of the version counts. */
    static List<ServiceOptionValue> withoutMasks(ServiceOfferingVersion version, List<ServiceOptionValue> current,
                                                 List<ServiceOptionValue> changed) {
        if (changed == null) {
            return null;
        }
        var result = new ArrayList<ServiceOptionValue>();
        for (var value : changed) {
            var id = value.getServiceOptionId();
            if (!OfferingSecrets.isMasked(version, id, value.getValue())) {
                result.add(value);
            } else if (current.stream().noneMatch(c -> c.getServiceOptionId().equals(id))) {
                result.add(new ServiceOptionValue(id, OfferingSecrets.defaultOf(version, id)
                        .orElseThrow(() -> new MaskedSecretWithoutValueException(id))));
            }
        }
        return result;
    }

    /** Copies of the current values, with the new ones in place of or in addition to them. */
    static List<ServiceOptionValue> mergeOptionValues(List<ServiceOptionValue> current, List<ServiceOptionValue> changed) {
        var merged = new LinkedHashMap<String, ServiceOptionValue>();
        for (var values : Arrays.asList(current, changed)) {
            if (values != null) {
                values.forEach(v -> merged.put(v.getServiceOptionId(),
                        new ServiceOptionValue(v.getServiceOptionId(), v.getValue())));
            }
        }
        return new ArrayList<>(merged.values());
    }

    private DockerComposeFile getDeployableComposeFile(ServiceOfferingVersion serviceOfferingVersion, ServiceOrder serviceOrder)
            throws JacksonException, ServiceOptionNotFoundException, InvalidServiceOfferingDefinitionException {
        DockerComposeFile deployableComposeFile = null;
        switch (serviceOfferingVersion.getDeploymentType())
        {
            case DOCKER_CONTAINER:
                deployableComposeFile = DockerContainerServiceOfferingOrderUtil
                        .generateDockerComposeFile(serviceOfferingVersion, serviceOrder);
                break;

            case DOCKER_COMPOSE:
                deployableComposeFile = DockerComposeFileParser.generateDeployableComposeFileForServiceOffering(
                        serviceOfferingVersion, serviceOrder.getServiceOptionValues());
                break;
        }

        if (deployableComposeFile == null) {
            throw new RuntimeException("Unable to create deployable Docker Compose File for order of service offering '"
                    + serviceOfferingVersion.getId() + "' version '" + serviceOfferingVersion.getVersion() + "'");
        }
        else {
            return deployableComposeFile;
        }
    }

    /**
     * Completes the update after the final job event of its ansible job (see
     * {@link org.eclipse.slm.service_management.features.service_deployment.impl.jobs.ServiceJobEventHandler}): on
     * success the DB representation of the service instance gets the new version; any other final status fails the
     * order.
     */
    public void onUpdateJobFinished(UpdateJobRun jobDetails, AnsibleJobEventMessage event) {
        var userUuid = jobDetails.getUserUuid();
        var serviceInstanceId = jobDetails.getServiceInstanceId();
        var serviceOfferingVersion = jobDetails.getServiceOfferingVersion();
        var serviceOrder = jobDetails.getServiceOrder();
        serviceOrder.setAnsibleJobId(event.getJobId());
        if (event.getStatus() == AnsibleJobStatus.SUCCESSFUL)
        {
            var optionalServiceInstance = this.serviceInstancePersistence
                    .getByIdUnfiltered(jobDetails.getServiceInstanceId());
            if (optionalServiceInstance.isPresent()) {
                var serviceInstance = optionalServiceInstance.get();
                serviceInstance.setServiceOfferingVersionId(jobDetails.getServiceOfferingVersion().getId());
                this.serviceInstancePersistence.update(serviceInstance);
                // only now: until the job succeeded the running version needs its access
                this.serviceInstanceClientCredentialsIssuer.removeUnusedAccess(serviceOfferingVersion,
                        serviceOrder.getServiceOptionValues(), serviceInstanceId);

                LOG.info("Service '" + serviceInstanceId + "' update for user '" + userUuid + "' to version '" + serviceOfferingVersion.getVersion() + "' successful");

                serviceOrder.setServiceOrderResult(ServiceOrderResult.SUCCESSFULL);
                var ownerGroups = this.serviceInstancePersistence.getOwnerGroups(serviceInstanceId);
                this.serviceInstanceEventMessageSender.sendMessage(
                        serviceInstance, ServiceInstanceEventType.UPDATED, ownerGroups);
                if (serviceOrder.getType() == ServiceOrderType.ROLLBACK) {
                    this.serviceInstanceEventMessageSender.sendMessage(
                            serviceInstance, ServiceInstanceEventType.ROLLED_BACK, ownerGroups);
                }
                // No verification after a rollback: the two versions must not roll each other back
                var rule = serviceOfferingVersion.getPostDeploymentCheck();
                if (rule != null && serviceOrder.getType() == ServiceOrderType.UPDATE) {
                    serviceOrder.setVerificationState(VerificationState.PENDING);
                    serviceOrder.setVerificationDeadline(new Date(System.currentTimeMillis() + rule.getWindowMinutes() * 60_000L));
                    serviceOrder.setLastCheckAt(null);
                }
            } else {
                LOG.error("Service instance '" + serviceInstanceId + "' not found, skipping update");
            }
        }
        else {
            serviceOrder.setServiceOrderResult(ServiceOrderResult.FAILED);
            LOG.info("Service '" + serviceInstanceId + "'not updated to version '" + serviceOfferingVersion.getVersion()
                    + "' for user '" + userUuid + "', because job '" + event.getJobId() +"' " + event.getStatus());
            if (serviceOrder.getType() == ServiceOrderType.ROLLBACK) {
                // The instance stays on the version that was rolled back from: tell the owners
                serviceOrder.setReason(("Rollback job " + event.getStatus() + ": the instance was not rolled back. "
                        + (serviceOrder.getReason() == null ? "" : serviceOrder.getReason())).trim());
                this.serviceInstancePersistence.getByIdUnfiltered(serviceInstanceId).ifPresent(instance ->
                        this.serviceInstanceEventMessageSender.sendMessage(instance,
                                ServiceInstanceEventType.CHECK_NEEDS_ATTENTION,
                                this.serviceInstancePersistence.getOwnerGroups(serviceInstanceId)));
            }
        }

        this.serviceOrderJpaRepository.save(serviceOrder);
    }
}
