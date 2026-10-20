package org.eclipse.slm.service_management.features.service_deployment.impl.update;

import com.fasterxml.jackson.core.JsonProcessingException;
import org.eclipse.slm.ansible_service.api.messaging.AnsibleJobEventMessage;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus;
import org.eclipse.slm.common.consul.model.exceptions.ConsulLoginFailedException;
import org.eclipse.slm.common.keycloak.config.KeycloakAdminClient;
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
import org.eclipse.slm.service_management.features.service_deployment.impl.jobs.ServiceJobRegistry;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstanceEventMessageSender;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancesConsulClient;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOptionNotFoundException;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrder;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersion;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrderResult;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.InvalidServiceOfferingDefinitionException;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstanceNotFoundException;
import org.apache.commons.lang3.NotImplementedException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.stream.Collectors;

@Component
public class ServiceUpdateHandler extends AbstractServiceDeploymentHandler {

    private final static Logger LOG = LoggerFactory.getLogger(ServiceUpdateHandler.class);

    private final ServiceInstanceEventMessageSender serviceInstanceEventMessageSender;

    private final ServiceOrderJpaRepository serviceOrderJpaRepository;

    public ServiceUpdateHandler(ServiceJobRegistry serviceJobRegistry,
                                KeycloakAdminClient keycloakAdminClient,
                                ResourceManagementClientFactory resourceManagementClientFactory,
                                ServiceOrderJpaRepository serviceOrderJpaRepository,
                                ServiceInstancesConsulClient serviceInstancesConsulClient,
                                ServiceInstanceEventMessageSender serviceInstanceEventMessageSender) {
        super(resourceManagementClientFactory, serviceInstancesConsulClient, serviceJobRegistry);
        this.serviceOrderJpaRepository = serviceOrderJpaRepository;
        this.serviceInstanceEventMessageSender = serviceInstanceEventMessageSender;
    }

    public UpdateJobRun updateServiceInstance(
            JwtAuthenticationToken jwtAuthenticationToken,
            ServiceInstance serviceInstance,
            ServiceOfferingVersion serviceOfferingVersion)
            throws JsonProcessingException, ServiceOptionNotFoundException, InvalidServiceOfferingDefinitionException, CapabilityServiceNotFoundException {

        var serviceOrders = serviceOrderJpaRepository.findByServiceInstanceId(serviceInstance.getId());
        var successfulServiceOrdersSortedDescendingCreated = serviceOrders.stream()
                .filter(so -> so.getServiceOrderResult().equals(ServiceOrderResult.SUCCESSFULL))
                .sorted(Comparator.comparing(ServiceOrder::getCreated).reversed())
                .collect(Collectors.toList());
        var latestServiceOrder = successfulServiceOrdersSortedDescendingCreated.get(0);

        var serviceHoster = this.getServiceHoster(jwtAuthenticationToken, latestServiceOrder.getDeploymentCapabilityServiceId());
        var deploymentCapability = (DeploymentCapability)serviceHoster.getCapabilityService().getCapability();

        switch (serviceOfferingVersion.getDeploymentType()) {
            case DOCKER_CONTAINER:
            case DOCKER_COMPOSE: {
                var deployableComposeFile = this.getDeployableComposeFile(serviceOfferingVersion, latestServiceOrder);
                var ansibleAction = this.getAnsibleDeployCapabilityAction(ActionType.UPDATE, deploymentCapability);
                var serviceName = serviceHoster.getCapabilityService().getServiceName();

                Map<String, Object> vars = new HashMap<>();
                vars.put("resource_id", serviceInstance.getResourceId().toString());
                vars.put("service_id", serviceInstance.getId().toString());
                vars.put("service_name", serviceName);
                // Service option values may contain secrets; they are part of the compose file (normal vars, visible
                // in the job request of the ansible_service).
                vars.put("docker_compose_file", deployableComposeFile);
                this.addExtraVarsForServiceRepositories(vars, serviceOfferingVersion);

                var updateServiceOrder = new ServiceOrder();
                updateServiceOrder.setServiceInstanceId(latestServiceOrder.getServiceInstanceId());
                updateServiceOrder.setDeploymentCapabilityServiceId(latestServiceOrder.getDeploymentCapabilityServiceId());
                updateServiceOrder.setServiceOptionValues(latestServiceOrder.getServiceOptionValues());
                var updateJobRun = new UpdateJobRun(
                        KeycloakTokenUtil.getUserUuid(jwtAuthenticationToken), serviceInstance.getId(),
                        updateServiceOrder, serviceInstance.getResourceId(), serviceOfferingVersion);
                this.runAnsibleCapabilityAction(KeycloakTokenUtil.getToken(jwtAuthenticationToken), ansibleAction,
                        serviceInstance.getResourceId(), serviceName, vars, updateJobRun);

                return updateJobRun;
            }

            default:
                throw new NotImplementedException("Update for deployment type '" + serviceOfferingVersion.getDeploymentType() + "' not supported");
        }
    }

    private void addExtraVarsForServiceRepositories(Map<String, Object> extraVarsMap, ServiceOfferingVersion serviceOfferingVersion) {
        if (serviceOfferingVersion.getServiceRepositories().size() > 0) {
            var dockerRegistriesVaultPaths = new ArrayList<String>();
            for (var serviceRepositoryId : serviceOfferingVersion.getServiceRepositories()) {
                dockerRegistriesVaultPaths.add("vendor_" + serviceOfferingVersion.getServiceOffering().getServiceVendor().getId() + "/" + serviceRepositoryId);
            }
            extraVarsMap.put("docker_registries_vault_paths", dockerRegistriesVaultPaths);
        }
    }

    private DockerComposeFile getDeployableComposeFile(ServiceOfferingVersion serviceOfferingVersion, ServiceOrder serviceOrder)
            throws JsonProcessingException, ServiceOptionNotFoundException, InvalidServiceOfferingDefinitionException {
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
     * success the Consul service of the service instance gets the new version; any other final status fails the order.
     */
    public void onUpdateJobFinished(UpdateJobRun jobDetails, AnsibleJobEventMessage event) {
        var userUuid = jobDetails.getUserUuid();
        var serviceInstanceId = jobDetails.getServiceInstanceId();
        var serviceOfferingVersion = jobDetails.getServiceOfferingVersion();
        var serviceOrder = jobDetails.getServiceOrder();
        if (event.getStatus() == AnsibleJobStatus.SUCCESSFUL)
        {
            // Update consul service of service instance
            try {
                var serviceInstance = this.serviceInstancesConsulClient.getServiceInstance(jobDetails.getServiceInstanceId());
                serviceInstance.setServiceOfferingVersionId(jobDetails.getServiceOfferingVersion().getId());
                this.serviceInstancesConsulClient.updateConsulServiceForServiceInstance(serviceInstance);

                LOG.info("Service '" + serviceInstanceId + "' update for user '" + userUuid + "' to version '" + serviceOfferingVersion.getVersion() + "' successful");

                serviceOrder.setServiceOrderResult(ServiceOrderResult.SUCCESSFULL);
                this.serviceInstanceEventMessageSender.sendMessage(serviceInstance, ServiceInstanceEventType.UPDATED);
            } catch (ConsulLoginFailedException | ServiceInstanceNotFoundException e) {
                // Class name only: messages of Consul client exceptions may contain tokens
                LOG.error("Updating Consul service of service instance '" + serviceInstanceId + "' failed ("
                        + e.getClass().getSimpleName() + ")");
            }
        }
        else {
            serviceOrder.setServiceOrderResult(ServiceOrderResult.FAILED);
            LOG.info("Service '" + serviceInstanceId + "'not updated to version '" + serviceOfferingVersion.getVersion()
                    + "' for user '" + userUuid + "', because job '" + event.getJobId() +"' " + event.getStatus());
        }

        this.serviceOrderJpaRepository.save(serviceOrder);
    }
}
