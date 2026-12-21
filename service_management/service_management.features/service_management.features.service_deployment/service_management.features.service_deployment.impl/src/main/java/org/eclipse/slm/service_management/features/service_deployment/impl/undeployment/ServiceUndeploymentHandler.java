package org.eclipse.slm.service_management.features.service_deployment.impl.undeployment;

import org.eclipse.slm.service_management.features.service_deployment.impl.jobs.RequestChannel;
import org.eclipse.slm.service_management.features.service_deployment.impl.deployment.ServiceOrderJpaRepository;
import org.eclipse.slm.ansible_service.api.messaging.AnsibleJobEventMessage;
import org.eclipse.slm.ansible_service.api.model.NamedSecretRef;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus;
import org.eclipse.slm.common.utils.keycloak.KeycloakTokenUtil;
import org.eclipse.slm.resource_management.features.capabilities.model.ClusterCapabilityService;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.ActionType;
import org.eclipse.slm.resource_management.service.client.ResourceManagementClientFactory;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.CapabilityServiceNotFoundException;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstance;
import org.eclipse.slm.service_management.features.service_deployment.impl.deployment.AbstractServiceDeploymentHandler;
import org.eclipse.slm.service_management.features.service_deployment.impl.deployment.ServiceInstanceClientCredentialsIssuer;
import org.eclipse.slm.service_management.features.service_deployment.api.events.ServiceInstanceEventType;
import org.eclipse.slm.service_management.features.service_deployment.api.undeployment.UndeploymentJobRun;
import org.eclipse.slm.service_management.features.service_deployment.impl.jobs.ServiceJobRegistry;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstanceEventMessageSender;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancePersistence;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.ServiceOfferingNotFoundException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.ServiceOfferingVersionNotFoundException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.kubernetes.KubernetesDeploymentDefinition;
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


    private final ServiceOfferingVersionHandler serviceOfferingVersionHandler;

    private final ServiceInstanceClientCredentialsIssuer serviceInstanceClientCredentialsIssuer;

    private final ServiceOrderJpaRepository serviceOrderJpaRepository;

    public ServiceUndeploymentHandler(
            ServiceJobRegistry serviceJobRegistry,
            ResourceManagementClientFactory resourceManagementClientFactory,
            ServiceOfferingVersionHandler serviceOfferingVersionHandler,
            ServiceInstancePersistence serviceInstancePersistence,
            ServiceInstanceEventMessageSender serviceInstanceEventMessageSender,
            ServiceInstanceClientCredentialsIssuer serviceInstanceClientCredentialsIssuer,
            ServiceOrderJpaRepository serviceOrderJpaRepository
    ) {
        super(resourceManagementClientFactory, serviceInstancePersistence, serviceJobRegistry);
        this.serviceOrderJpaRepository = serviceOrderJpaRepository;
        this.serviceInstanceClientCredentialsIssuer = serviceInstanceClientCredentialsIssuer;
        this.serviceOfferingVersionHandler = serviceOfferingVersionHandler;
        this.serviceInstanceEventMessageSender = serviceInstanceEventMessageSender;
    }

    public void deleteService(JwtAuthenticationToken jwtAuthenticationToken, ServiceInstance serviceInstance)
            throws ServiceOfferingNotFoundException, ServiceOfferingVersionNotFoundException, CapabilityServiceNotFoundException {
        this.deleteService(jwtAuthenticationToken, serviceInstance, null, null);
    }

    /**
     * @param onBehalfOf      person whose rights were checked when the token is the system token, else null
     * @param changeRequestId change request that authorised the undeployment, or null
     */
    public void deleteService(JwtAuthenticationToken jwtAuthenticationToken, ServiceInstance serviceInstance,
                              String onBehalfOf, java.util.UUID changeRequestId)
            throws ServiceOfferingNotFoundException, ServiceOfferingVersionNotFoundException, CapabilityServiceNotFoundException {
        var serviceOfferingVersion = serviceOfferingVersionHandler
                .getServiceOfferingVersionById(serviceInstance.getServiceOfferingId(), serviceInstance.getServiceOfferingVersionId());

        var serviceHoster = this.getServiceHoster(jwtAuthenticationToken, serviceInstance.getCapabilityServiceId());

        var ansibleAction = this.getAnsibleDeployCapabilityAction(ActionType.UNDEPLOY, serviceHoster, jwtAuthenticationToken);
        var serviceName = serviceHoster.getCapabilityService().getServiceName();

        var secretRefs = new ArrayList<NamedSecretRef>();
        Map<String, Object> vars = new HashMap<>();
        vars.put("service_id", serviceInstance.getId().toString());
        vars.put("service_name", serviceName);

        switch (serviceOfferingVersion.getDeploymentType()) {
            case KUBERNETES: {
                var kubernetesServiceOffering = (KubernetesDeploymentDefinition) serviceOfferingVersion.getDeploymentDefinition();
                vars.put("manifest_file", kubernetesServiceOffering.getManifestFile());
                // kubeconfig of the cluster: Vault resources/<cluster id>, the cluster is the service hoster; a
                // single-host capability has no such secret (its playbooks read the kubeconfig on the host)
                if (serviceHoster.getCapabilityService() instanceof ClusterCapabilityService) {
                    secretRefs.add(kubernetesClusterSecretRef(serviceInstance.getCapabilityServiceId()));
                }
            }
        }

        var undeploymentJobRun = new UndeploymentJobRun(
                KeycloakTokenUtil.getUserUuid(jwtAuthenticationToken), serviceInstance.getId(), serviceInstance.getResourceId());
        undeploymentJobRun.setOnBehalfOf(onBehalfOf);
        undeploymentJobRun.setChangeRequestId(changeRequestId);
        undeploymentJobRun.setRequestedVia(RequestChannel.of(jwtAuthenticationToken));
        // The observation window of an earlier update ends before the job starts: no automatic rollback must deploy
        // the service again, not even from a check result that arrives while the job is being started
        this.serviceOrderJpaRepository.abortPendingVerification(serviceInstance.getId());
        if (serviceHoster.getCapabilityService() instanceof ClusterCapabilityService) {
            // on the members of the cluster, see runAnsibleCapabilityAction(..., ServiceHoster, ...)
            this.runAnsibleCapabilityAction(KeycloakTokenUtil.getToken(jwtAuthenticationToken), ansibleAction,
                    serviceHoster, serviceName, vars, secretRefs, Map.of(), undeploymentJobRun);
        } else {
            this.runAnsibleCapabilityAction(KeycloakTokenUtil.getToken(jwtAuthenticationToken), ansibleAction,
                    serviceInstance.getResourceId(), serviceName, vars, secretRefs, Map.of(), undeploymentJobRun);
        }
    }

    /**
     * Completes the undeployment after the final job event of its ansible job (see
     * {@link org.eclipse.slm.service_management.features.service_deployment.impl.jobs.ServiceJobEventHandler}): on
     * success the DB representation of the service instance (and its access policies) is removed; any other final status
     * is only logged.
     */
    public void onUndeploymentJobFinished(UndeploymentJobRun jobDetails, AnsibleJobEventMessage event) {
        var userUuid = jobDetails.getUserUuid();
        var serviceInstanceId = jobDetails.getServiceInstanceId();

        if (event.getStatus() == AnsibleJobStatus.SUCCESSFUL) {
            var optionalServiceInstance = this.serviceInstancePersistence.getByIdUnfiltered(serviceInstanceId);
            if (optionalServiceInstance.isPresent()) {
                var serviceInstance = optionalServiceInstance.get();
                var ownerGroups = this.serviceInstancePersistence.getOwnerGroups(serviceInstanceId);
                this.serviceInstancePersistence.delete(serviceInstanceId);
                // Keycloak client of the instance, if the offering needed one (no-op otherwise)
                this.serviceInstanceClientCredentialsIssuer.deleteClient(serviceInstanceId);
                this.serviceInstanceEventMessageSender.sendMessage(
                        serviceInstance, ServiceInstanceEventType.DELETED, ownerGroups);
            } else {
                LOG.error("Service instance '" + serviceInstanceId + "' not found, skipping deletion");
            }
        }
        else {
            LOG.info("Service undeployed for service '" + serviceInstanceId + "' and user '" + userUuid + "' " +
                    "failed, because job '" + event.getJobId() + "' " + event.getStatus());
        }
    }
}
