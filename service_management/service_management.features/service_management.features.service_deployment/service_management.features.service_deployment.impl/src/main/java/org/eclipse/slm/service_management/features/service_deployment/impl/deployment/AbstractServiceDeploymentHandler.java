package org.eclipse.slm.service_management.features.service_deployment.impl.deployment;

import org.eclipse.slm.ansible_service.api.model.NamedSecretRef;
import org.eclipse.slm.resource_management.features.capabilities.model.Capability;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.ActionType;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.AnsibleAction;
import org.eclipse.slm.resource_management.features.capabilities.providers.ServiceHoster;
import org.eclipse.slm.resource_management.features.capabilities.providers.ServiceHosterFilter;
import org.eclipse.slm.resource_management.service.client.ResourceManagementClientFactory;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.CapabilityServiceNotFoundException;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceJobRun;
import org.eclipse.slm.service_management.features.service_deployment.impl.jobs.ServiceJobRegistry;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancesConsulClient;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.List;
import java.util.Map;
import java.util.UUID;

public class AbstractServiceDeploymentHandler {

    /** Vault KV engine of the cluster secrets of Resource Management (kubeconfig at {@code resources/<cluster id>}). */
    protected static final String KUBERNETES_CLUSTER_SECRET_ENGINE = "resources";
    /** Name of the secret ref the Kubernetes playbooks read as {@code slm_secrets.refs.kubernetes_cluster}. */
    protected static final String KUBERNETES_CLUSTER_SECRET_REF = "kubernetes_cluster";

    /** Secret ref of the kubeconfig of the Kubernetes cluster (= deployment capability service) {@code clusterId}. */
    protected static NamedSecretRef kubernetesClusterSecretRef(UUID clusterId) {
        return new NamedSecretRef(KUBERNETES_CLUSTER_SECRET_REF, KUBERNETES_CLUSTER_SECRET_ENGINE, clusterId.toString());
    }

    protected final ResourceManagementClientFactory resourceManagementClientFactory;

    protected final ServiceInstancesConsulClient serviceInstancesConsulClient;

    protected final ServiceJobRegistry serviceJobRegistry;

    public AbstractServiceDeploymentHandler(ResourceManagementClientFactory resourceManagementClientFactory,
                                            ServiceInstancesConsulClient serviceInstancesConsulClient,
                                            ServiceJobRegistry serviceJobRegistry) {
        this.resourceManagementClientFactory = resourceManagementClientFactory;
        this.serviceInstancesConsulClient = serviceInstancesConsulClient;
        this.serviceJobRegistry = serviceJobRegistry;
    }

    protected AnsibleAction getAnsibleDeployCapabilityAction(ActionType actionType, Capability capability) {
        if (capability.getActions().containsKey(actionType)) {
            var capabilityAction = capability.getActions().get(actionType);

            if (capabilityAction instanceof AnsibleAction ansibleAction) {
                return ansibleAction;
            }
            else {
                throw new RuntimeException("'CapabilityActionType." + actionType + "' of Deployment Capability '"
                        + capability.getName() + "' needs to be of type 'AnsibleAction'");
            }
        }
        else {
            throw new RuntimeException("Deployment Capability '" + capability.getName() + "' has no 'CapabilityActionType."
                    + actionType + "'");
        }
    }

    /**
     * Registers {@code jobRun} and starts {@code action} as job of the ansible_service with correlation
     * {@code (jobRun.correlationType, jobRun.serviceInstanceId)}; the result arrives as job event (see
     * {@link org.eclipse.slm.service_management.features.service_deployment.impl.jobs.ServiceJobEventHandler}).
     *
     * @see ServiceJobRegistry#submit
     */
    protected void runAnsibleCapabilityAction(String userToken, AnsibleAction action, UUID resourceId,
                                              String serviceName, Map<String, Object> vars, ServiceJobRun jobRun) {
        this.serviceJobRegistry.submit(jobRun, userToken, action, resourceId, serviceName, vars);
    }

    /** Like the variant without secrets, with extra secret refs and secret variables (see {@link ServiceJobRegistry#submit}). */
    protected void runAnsibleCapabilityAction(String userToken, AnsibleAction action, UUID resourceId,
                                              String serviceName, Map<String, Object> vars,
                                              List<NamedSecretRef> secretRefs, Map<String, String> secretVars,
                                              ServiceJobRun jobRun) {
        this.serviceJobRegistry.submit(jobRun, userToken, action, resourceId, serviceName, vars, secretRefs, secretVars);
    }

    protected ServiceHoster getServiceHoster(
            JwtAuthenticationToken jwtAuthenticationToken, UUID deploymentCapabilityServiceId)
            throws CapabilityServiceNotFoundException {
        var accessToken = jwtAuthenticationToken.getToken().getTokenValue();
        var resourceManagementClient = resourceManagementClientFactory.createWithBearerTokenAuth(accessToken);

        var serviceHosterFilter = new ServiceHosterFilter.Builder()
                .capabilityServiceId(deploymentCapabilityServiceId)
                .build();
        var serviceHosters = resourceManagementClient.providers().getServiceHosters(serviceHosterFilter);

        if (!serviceHosters.isEmpty()) {
            return serviceHosters.get(0);
        }

        throw new CapabilityServiceNotFoundException(deploymentCapabilityServiceId);
    }

    /** Id of the resource (single host) or cluster (multi host) the capability service of the hoster runs on. */
    protected static UUID getResourceIdOfServiceHoster(ServiceHoster serviceHoster) {
        return serviceHoster.getCapabilityService().getResourceId();
    }
}
