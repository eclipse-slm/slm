package org.eclipse.slm.service_management.features.service_deployment.impl.deployment;

import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.MaskedSecretWithoutValueException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.OfferingSecrets;
import org.eclipse.slm.service_management.features.service_deployment.impl.jobs.RequestChannel;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedJobType;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedServiceJob;
import org.eclipse.slm.service_management.features.service_deployment.impl.gates.JobGateService;
import java.util.Optional;

import tools.jackson.core.JacksonException;
import org.eclipse.slm.common.parent.service.controller.SystemVariableHandler;
import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.common.utils.keycloak.KeycloakTokenUtil;
import org.eclipse.slm.service_management.features.service_deployment.impl.dependencies.OfferingDependencyChecker;
import org.eclipse.slm.resource_management.common.model.MatchingResourceDTO;
import org.eclipse.slm.resource_management.features.capabilities.model.ClusterCapabilityService;
import org.eclipse.slm.resource_management.features.capabilities.model.CapabilityService;
import org.eclipse.slm.resource_management.features.capabilities.model.DeviceCapabilityService;
import org.eclipse.slm.resource_management.features.capabilities.providers.ServiceHosterFilter;
import org.eclipse.slm.resource_management.service.client.ResourceManagementClientFactory;
import org.eclipse.slm.service_management.common.api.variables.DeploymentVariableType;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.CapabilityServiceNotFoundException;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOfferingOrderService;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOptionNotFoundException;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferings.ServiceOfferingHandler;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions.ServiceOfferingVersionHandler;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions.ServiceOfferingVersionRequirementsHandler;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrder;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.InvalidServiceOfferingDefinitionException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.ServiceOfferingNotFoundException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.ServiceOfferingVersionNotFoundException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionValue;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionValueType;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersion;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import javax.net.ssl.SSLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

@Component
public class ServiceOfferingOrderHandler implements ServiceOfferingOrderService {

    private static final Logger LOG = LoggerFactory.getLogger(ServiceOfferingOrderHandler.class);

    private final ServiceOfferingHandler serviceOfferingHandler;

    private final ServiceOfferingVersionHandler serviceOfferingVersionHandler;

    private final ServiceDeploymentHandler serviceDeploymentHandler;

    private final ResourceManagementClientFactory resourceManagementClientFactory;

    private final ServiceOfferingVersionRequirementsHandler serviceOfferingVersionRequirementsHandler;

    private final SystemVariableHandler systemVariableHandler;

    private final ServiceInstanceClientCredentialsIssuer serviceInstanceClientCredentialsIssuer;

    private final OfferingDependencyChecker offeringDependencyChecker;

    private final JobGateService jobGateService;

    public ServiceOfferingOrderHandler(ServiceOfferingHandler serviceOfferingHandler,
                                       ServiceOfferingVersionHandler serviceOfferingVersionHandler,
                                       ServiceDeploymentHandler serviceDeploymentHandler,
                                       ResourceManagementClientFactory resourceManagementClientFactory,
                                       ServiceOfferingVersionRequirementsHandler serviceOfferingVersionRequirementsHandler,
                                       SystemVariableHandler systemVariableHandler,
                                       ServiceInstanceClientCredentialsIssuer serviceInstanceClientCredentialsIssuer,
                                       OfferingDependencyChecker offeringDependencyChecker,
                                       JobGateService jobGateService) {
        this.serviceOfferingHandler = serviceOfferingHandler;
        this.serviceOfferingVersionHandler = serviceOfferingVersionHandler;
        this.serviceDeploymentHandler = serviceDeploymentHandler;
        this.resourceManagementClientFactory = resourceManagementClientFactory;
        this.serviceOfferingVersionRequirementsHandler = serviceOfferingVersionRequirementsHandler;
        this.systemVariableHandler = systemVariableHandler;
        this.serviceInstanceClientCredentialsIssuer = serviceInstanceClientCredentialsIssuer;
        this.offeringDependencyChecker = offeringDependencyChecker;
        this.jobGateService = jobGateService;
    }

    /**
     * Non-editable service options always get their default value: a value provided for such an option in the order
     * (the UI sends values for all options) is replaced by the default value, a missing one is added. A non-editable
     * option without default value gets no value. Values of editable options are kept. Runs before the values of
     * system and deployment variables are resolved, so these are resolved from the default value as well.
     */
    static void applyDefaultValuesOfNonEditableServiceOptions(ServiceOfferingVersion serviceOfferingVersion,
                                                              ServiceOrder serviceOrder) {
        var serviceOptionValues = new ArrayList<ServiceOptionValue>(serviceOrder.getServiceOptionValues());
        for (var serviceOptionCategory : serviceOfferingVersion.getServiceOptionCategories()) {
            for (var serviceOption : serviceOptionCategory.getServiceOptions()) {
                if (serviceOption.getEditable()) {
                    continue;
                }
                serviceOptionValues.removeIf(sov -> sov.getServiceOptionId().equals(serviceOption.getId()));
                if (serviceOption.getDefaultValue() != null) {
                    serviceOptionValues.add(new ServiceOptionValue(serviceOption.getId(), serviceOption.getDefaultValue()));
                }
            }
        }
        serviceOrder.setServiceOptionValues(serviceOptionValues);
    }

    /** A mask sent back for an option (default value of type PASSWORD the caller does not see) is its default value. */
    static void applyDefaultValuesOfMaskedServiceOptions(ServiceOfferingVersion serviceOfferingVersion,
                                                         ServiceOrder serviceOrder) {
        serviceOrder.setServiceOptionValues(new ArrayList<>(serviceOrder.getServiceOptionValues().stream()
                .map(value -> OfferingSecrets.isMasked(serviceOfferingVersion, value.getServiceOptionId(), value.getValue())
                        ? new ServiceOptionValue(value.getServiceOptionId(),
                                OfferingSecrets.defaultOf(serviceOfferingVersion, value.getServiceOptionId())
                                        .orElseThrow(() -> new MaskedSecretWithoutValueException(value.getServiceOptionId())))
                        : value)
                .toList()));
    }

    @Override
    public Optional<GatedServiceJob> orderServiceOfferingById(UUID serviceOfferingId, UUID serviceOfferingVersionId,
                                         ServiceOrder serviceOrder,
                                         JwtAuthenticationToken jwtAuthenticationToken)
            throws SSLException, JacksonException, ServiceOptionNotFoundException, ServiceOfferingNotFoundException, ServiceOfferingVersionNotFoundException, InvalidServiceOfferingDefinitionException, CapabilityServiceNotFoundException {
        var serviceOffering = this.serviceOfferingHandler.getServiceOfferingById(serviceOfferingId);
        var serviceOfferingVersion = this.serviceOfferingVersionHandler
                .getServiceOfferingVersionById(serviceOfferingId, serviceOfferingVersionId);
        applyDefaultValuesOfNonEditableServiceOptions(serviceOfferingVersion, serviceOrder);
        applyDefaultValuesOfMaskedServiceOptions(serviceOfferingVersion, serviceOrder);
        this.checkDependencies(serviceOfferingVersion, serviceOrder, jwtAuthenticationToken);
        // The id of the new service instance is decided here (a value sent by the client is ignored), as the
        // deployment variables AAS_CLIENT_ID and SLM_CLIENT_ID depend on it
        var serviceInstanceId = UUID.randomUUID();
        serviceOrder.setServiceInstanceId(serviceInstanceId);
        serviceOrder.setRequestedVia(RequestChannel.of(jwtAuthenticationToken));
        // Check if values for all required service options are provided and get values for template variables
        for (var serviceOptionCategory : serviceOfferingVersion.getServiceOptionCategories()) {
            for (var serviceOption : serviceOptionCategory.getServiceOptions()) {
                if (serviceOption.getRequired()) {
                    var optionalServiceOptionValue = serviceOrder.getServiceOptionValues()
                            .stream().filter(sov -> sov.getServiceOptionId().contentEquals(serviceOption.getId())).findAny();
                    if (optionalServiceOptionValue.isEmpty()) {
                        throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                                "Value for required service option '" + serviceOption.getKey() + "' is missing");
                    }
                }

                if (serviceOption.getValueType().equals(ServiceOptionValueType.SYSTEM_VARIABLE) ||
                        serviceOption.getValueType().equals(ServiceOptionValueType.DEPLOYMENT_VARIABLE)) {
                    var optionalServiceOptionValue = serviceOrder.getServiceOptionValues()
                            .stream().filter(sov -> sov.getServiceOptionId().contentEquals(serviceOption.getId())).findAny();

                    if (optionalServiceOptionValue.isEmpty()) {
                        throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                                "Service option value for '" + serviceOption.getKey() + "' is missing");
                    }
                    else {
                        switch (serviceOption.getValueType()) {
                            case SYSTEM_VARIABLE -> {
                                var templateVariableKey = optionalServiceOptionValue.get().getValue().toString();
                                var templateVariableValue = systemVariableHandler.getValueForSystemVariable(templateVariableKey);
                                optionalServiceOptionValue.get().setValue(templateVariableValue);
                            }

                            case DEPLOYMENT_VARIABLE -> {
                                var deploymentVariableTypeString = optionalServiceOptionValue.get().getValue().toString();
                                var deploymentVariable = DeploymentVariableType.valueOf(deploymentVariableTypeString);
                                var accessToken = KeycloakTokenUtil.getToken(jwtAuthenticationToken);
                                switch (deploymentVariable) {
                                    case TARGET_RESOURCE_ID -> {
                                        var resourceManagementClient = resourceManagementClientFactory.createWithBearerTokenAuth(accessToken);

                                        var serviceHosterFilter = new ServiceHosterFilter.Builder()
                                                .capabilityServiceId(serviceOrder.getDeploymentCapabilityServiceId())
                                                .build();
                                        var serviceHosters = resourceManagementClient.providers().getServiceHosters(serviceHosterFilter);
                                        var resourceId = this.getResourceIdOfServiceHoster(serviceHosters.get(0).getCapabilityService());
                                        optionalServiceOptionValue.get().setValue(resourceId);
                                    }

                                    case TARGET_RESOURCE_IP -> {
                                        var resourceManagementClient = resourceManagementClientFactory.createWithBearerTokenAuth(accessToken);
                                        var serviceHosterFilter = new ServiceHosterFilter.Builder()
                                                .capabilityServiceId(serviceOrder.getDeploymentCapabilityServiceId())
                                                .build();
                                        var serviceHosters = resourceManagementClient.providers().getServiceHosters(serviceHosterFilter);
                                        var resourceIp = this.getResourceIpOfServiceHoster(serviceHosters.get(0).getCapabilityService(), accessToken);
                                        optionalServiceOptionValue.get().setValue(resourceIp);
                                    }

                                    case AAS_TOKEN_URL, SLM_TOKEN_URL -> optionalServiceOptionValue.get()
                                            .setValue(this.serviceInstanceClientCredentialsIssuer.tokenUrl());

                                    // Both refer to the same client of the service instance
                                    case AAS_CLIENT_ID, SLM_CLIENT_ID -> optionalServiceOptionValue.get()
                                            .setValue(ServiceInstanceClientCredentialsIssuer.clientId(serviceInstanceId));

                                    case SLM_API_URL -> optionalServiceOptionValue.get()
                                            .setValue(this.serviceInstanceClientCredentialsIssuer.serviceManagementUrl());

                                    // Stay the variable name in the order, the secret is issued when the compose
                                    // file / manifest is generated (see ServiceInstanceClientCredentialsIssuer)
                                    case AAS_CLIENT_SECRET, SLM_CLIENT_SECRET -> { }
                                }
                            }
                        }
                    }
                }

            }
        }

        // Production window of the target resource (resolved with the caller's rights)
        var resourceId = this.serviceDeploymentHandler.getResourceIdOfCapabilityService(jwtAuthenticationToken,
                serviceOrder.getDeploymentCapabilityServiceId());
        var gated = this.jobGateService.gate(GatedJobType.DEPLOY, resourceId, serviceInstanceId,
                serviceOrder.getOnBehalfOf(), serviceOrder.getChangeRequestId(), jwtAuthenticationToken, job -> {
                    job.setServiceOfferingId(serviceOfferingId);
                    job.setServiceOfferingVersionId(serviceOfferingVersionId);
                    job.setDeploymentCapabilityServiceId(serviceOrder.getDeploymentCapabilityServiceId());
                    job.setServiceOptionValues(new ArrayList<>(serviceOrder.getServiceOptionValues()));
                    job.setReason(serviceOrder.getReason());
                    job.setOwners(serviceOrder.getOwners() == null ? null : new ArrayList<>(serviceOrder.getOwners()));
                    job.setOperators(serviceOrder.getOperators() == null ? null : new ArrayList<>(serviceOrder.getOperators()));
                });
        if (gated.isPresent()) {
            return gated;
        }
        this.serviceDeploymentHandler.deployServiceOfferingToResource(jwtAuthenticationToken, serviceOfferingVersion, serviceOrder);
        return Optional.empty();
    }

    /**
     * Checks the dependencies of the version on other service offerings (see {@link OfferingDependencyChecker}); with
     * enforcement ENFORCE an unfulfilled dependency rejects the order with HTTP 409, with WARN it is logged.
     */
    private void checkDependencies(ServiceOfferingVersion serviceOfferingVersion, ServiceOrder serviceOrder,
                                   JwtAuthenticationToken jwtAuthenticationToken) {
        if (serviceOfferingVersion.getDependencies() == null || serviceOfferingVersion.getDependencies().isEmpty()) {
            return;
        }
        UUID resourceId = null;
        if (serviceOrder.getDeploymentCapabilityServiceId() != null) {
            var resourceManagementClient = resourceManagementClientFactory
                    .createWithBearerTokenAuth(KeycloakTokenUtil.getToken(jwtAuthenticationToken));
            var serviceHosters = resourceManagementClient.providers().getServiceHosters(new ServiceHosterFilter.Builder()
                    .capabilityServiceId(serviceOrder.getDeploymentCapabilityServiceId())
                    .build());
            if (!serviceHosters.isEmpty()) {
                resourceId = this.getResourceIdOfServiceHoster(serviceHosters.get(0).getCapabilityService());
            }
        }
        this.offeringDependencyChecker.checkAndEnforce(serviceOfferingVersion, resourceId,
                UserContext.fromJwt(jwtAuthenticationToken));
    }

    public List<MatchingResourceDTO> getCapabilityServicesMatchingServiceRequirements(UUID serviceOfferingId,
                                                                                      UUID serviceOfferingVersionId,
                                                                                      JwtAuthenticationToken jwtAuthenticationToken)
            throws SSLException, ServiceOfferingNotFoundException, ServiceOfferingVersionNotFoundException {
        var serviceOffering = this.serviceOfferingHandler.getServiceOfferingById(serviceOfferingId);
        var serviceOfferingVersion = this.serviceOfferingVersionHandler
                .getServiceOfferingVersionById(serviceOfferingId, serviceOfferingVersionId);

        var serviceOfferingDeploymentType = serviceOfferingVersion.getDeploymentDefinition().getDeploymentType();
        var accessToken = KeycloakTokenUtil.getToken(jwtAuthenticationToken);
        var resourceManagementClient = resourceManagementClientFactory.createWithBearerTokenAuth(accessToken);

        var serviceHosterFilter = new ServiceHosterFilter.Builder()
                .supportedDeploymentType(serviceOfferingDeploymentType)
                .build();
        var serviceHosters = resourceManagementClient.providers().getServiceHosters(serviceHosterFilter);

        serviceHosters = serviceHosters.stream()
                .filter(sh -> {
                    if (sh.getCapabilityService() instanceof DeviceCapabilityService) {
                        try {
                            var deviceCapabilityService = (DeviceCapabilityService) sh.getCapabilityService();
                            var resourceId = deviceCapabilityService.getResourceId();

                            return serviceOfferingVersion.getServiceRequirements()
                                    .stream()
                                    .allMatch(requirementDTO -> serviceOfferingVersionRequirementsHandler
                                            .isRequirementFulfilledByResource(requirementDTO, resourceId, jwtAuthenticationToken));
                        } catch (Exception e) {
                            LOG.error("Error while checking service requirements for resource '" + ((DeviceCapabilityService) sh.getCapabilityService()).getResourceId() + "'", e);
                            return false;
                        }
                    }
                    else {
                        return true;
                    }
                }).collect(Collectors.toList());

        var matchingResources = new ArrayList<MatchingResourceDTO>();
        for (var serviceHoster : serviceHosters) {
            var resourceId = this.getResourceIdOfServiceHoster(serviceHoster.getCapabilityService());

            var matchingResource = new MatchingResourceDTO(
                    resourceId,
                    serviceHoster.getCapabilityService().getServiceId(),
                    serviceHoster.getCapabilityService() instanceof ClusterCapabilityService);
            matchingResources.add(matchingResource);
        }

        return matchingResources;
    }

    private UUID getResourceIdOfServiceHoster(CapabilityService capabilityService) {
        UUID resourceId;
        if (capabilityService instanceof DeviceCapabilityService) {
            resourceId = ((DeviceCapabilityService)capabilityService).getResourceId();
        }
        else {
            resourceId = capabilityService.getResourceId();
        }

        return resourceId;
    }

    private String getResourceIpOfServiceHoster(CapabilityService capabilityService, String accessToken) {
        var resourceId = this.getResourceIdOfServiceHoster(capabilityService);
        var client = resourceManagementClientFactory.createWithBearerTokenAuth(accessToken);
        var resource = client.resources().getResource(resourceId).getBody();
        return (resource != null && resource.getIp() != null) ? resource.getIp() : "N/A";
    }
}

