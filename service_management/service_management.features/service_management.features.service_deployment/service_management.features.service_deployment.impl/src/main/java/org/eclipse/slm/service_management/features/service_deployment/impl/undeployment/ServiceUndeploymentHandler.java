package org.eclipse.slm.service_management.features.service_deployment.impl.undeployment;

import org.eclipse.slm.ansible_service.api.messaging.AnsibleJobEventMessage;
import org.eclipse.slm.ansible_service.api.model.NamedSecretRef;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus;
import org.eclipse.slm.common.consul.model.catalog.Service;
import org.eclipse.slm.common.consul.model.exceptions.ConsulLoginFailedException;
import org.eclipse.slm.common.keycloak.config.KeycloakAdminClient;
import org.eclipse.slm.common.utils.keycloak.KeycloakTokenUtil;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.ActionType;
import org.eclipse.slm.resource_management.service.client.ResourceManagementClientFactory;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.CapabilityServiceNotFoundException;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstance;
import org.eclipse.slm.service_management.features.service_deployment.impl.deployment.AbstractServiceDeploymentHandler;
import org.eclipse.slm.service_management.features.service_deployment.api.events.ServiceInstanceEventType;
import org.eclipse.slm.service_management.features.service_deployment.api.undeployment.UndeploymentJobRun;
import org.eclipse.slm.service_management.features.service_deployment.impl.jobs.ServiceJobRegistry;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstanceEventMessageSender;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancesConsulClient;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.ServiceOfferingNotFoundException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.ServiceOfferingVersionNotFoundException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.kubernetes.KubernetesDeploymentDefinition;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstanceNotFoundException;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions.ServiceOfferingVersionHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

import java.util.*;

@Component
public class ServiceUndeploymentHandler extends AbstractServiceDeploymentHandler {

    private final static Logger LOG = LoggerFactory.getLogger(ServiceUndeploymentHandler.class);

    private final ServiceInstanceEventMessageSender serviceInstanceEventMessageSender;

    private final KeycloakAdminClient keycloakAdminClient;

    private final ServiceOfferingVersionHandler serviceOfferingVersionHandler;

    public ServiceUndeploymentHandler(
            ServiceJobRegistry serviceJobRegistry,
            KeycloakAdminClient keycloakAdminClient,
            ResourceManagementClientFactory resourceManagementClientFactory,
            ServiceOfferingVersionHandler serviceOfferingVersionHandler,
            ServiceInstancesConsulClient serviceInstancesConsulClient,
            ServiceInstanceEventMessageSender serviceInstanceEventMessageSender
    ) {
        super(resourceManagementClientFactory, serviceInstancesConsulClient, serviceJobRegistry);
        this.keycloakAdminClient = keycloakAdminClient;
        this.serviceOfferingVersionHandler = serviceOfferingVersionHandler;
        this.serviceInstanceEventMessageSender = serviceInstanceEventMessageSender;
    }

    public void deleteService(JwtAuthenticationToken jwtAuthenticationToken, List<Service> consulService)
            throws ServiceOfferingNotFoundException, ServiceOfferingVersionNotFoundException, CapabilityServiceNotFoundException {
        if (consulService.isEmpty())
        {
            throw new RuntimeException("List contains no services");
        }

        var serviceMetaData = consulService.get(0).getServiceMeta();
        var serviceTags = consulService.get(0).getServiceTags();
        var serviceInstance = ServiceInstance.Companion.ofMetaDataAndTags(new HashMap<>(serviceMetaData), new ArrayList<>(serviceTags));

        var serviceOfferingVersion = serviceOfferingVersionHandler
                .getServiceOfferingVersionById(serviceInstance.getServiceOfferingId(), serviceInstance.getServiceOfferingVersionId());

        var serviceHoster = this.getServiceHoster(jwtAuthenticationToken, serviceInstance.getCapabilityServiceId());

        var ansibleAction = this.getAnsibleDeployCapabilityAction(ActionType.UNDEPLOY, serviceHoster.getCapabilityService().getCapability());
        var serviceName = serviceHoster.getCapabilityService().getServiceName();

        var secretRefs = new ArrayList<NamedSecretRef>();
        Map<String, Object> vars = new HashMap<>();
        vars.put("service_id", serviceInstance.getId().toString());
        vars.put("service_name", serviceName);

        switch (serviceOfferingVersion.getDeploymentType()) {
            case KUBERNETES: {
                var kubernetesServiceOffering = (KubernetesDeploymentDefinition) serviceOfferingVersion.getDeploymentDefinition();
                vars.put("manifest_file", kubernetesServiceOffering.getManifestFile());
                // kubeconfig of the cluster: Vault resources/<cluster id>, the cluster is the service hoster
                secretRefs.add(kubernetesClusterSecretRef(serviceInstance.getCapabilityServiceId()));
            }
        }

        var undeploymentJobRun = new UndeploymentJobRun(
                KeycloakTokenUtil.getUserUuid(jwtAuthenticationToken), serviceInstance.getId(), serviceInstance.getResourceId());
        this.runAnsibleCapabilityAction(KeycloakTokenUtil.getToken(jwtAuthenticationToken), ansibleAction,
                serviceInstance.getResourceId(), serviceName, vars, secretRefs, Map.of(), undeploymentJobRun);
    }

    /**
     * Completes the undeployment after the final job event of its ansible job (see
     * {@link org.eclipse.slm.service_management.features.service_deployment.impl.jobs.ServiceJobEventHandler}): on
     * success the Keycloak role and the Consul service of the service instance are removed; any other final status is
     * only logged.
     */
    public void onUndeploymentJobFinished(UndeploymentJobRun jobDetails, AnsibleJobEventMessage event) {
        var userUuid = jobDetails.getUserUuid();
        var serviceInstanceId = jobDetails.getServiceInstanceId();

        if (event.getStatus() == AnsibleJobStatus.SUCCESSFUL) {
            // Remove role for service instance in Keycloak
            var serviceKeycloakRoleName = "service_" + serviceInstanceId;
            this.keycloakAdminClient.deleteRealmRole(serviceKeycloakRoleName);

            // Remove Consul service of service instance
            try {
                var serviceInstance = this.serviceInstancesConsulClient.getServiceInstance(serviceInstanceId);
                this.serviceInstancesConsulClient.deregisterConsulServiceForServiceInstance(serviceInstance);
                this.serviceInstanceEventMessageSender.sendMessage(serviceInstance, ServiceInstanceEventType.DELETED);
            } catch (ConsulLoginFailedException | ServiceInstanceNotFoundException e) {
                // Class name only: messages of Consul client exceptions may contain tokens
                LOG.error("Removing Consul service of service instance '" + serviceInstanceId + "' failed ("
                        + e.getClass().getSimpleName() + ")");
            }
        }
        else {
            LOG.info("Service undeployed for service '" + serviceInstanceId + "' and user '" + userUuid + "' " +
                    "failed, because job '" + event.getJobId() + "' " + event.getStatus());
        }
    }
}
