package org.eclipse.slm.service_management.features.service_deployment.impl.deployment;

import org.eclipse.slm.common.credentials.vault.OwnerGroupVault;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestAction;
import org.eclipse.slm.service_management.features.change_requests.api.guard.ChangeControlGuard;
import org.eclipse.slm.service_management.features.change_requests.api.guard.ServiceOperation;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.DeploymentJobRun;
import org.eclipse.slm.service_management.features.service_deployment.api.undeployment.UndeploymentJobRun;
import org.eclipse.slm.service_management.features.service_deployment.api.update.UpdateJobRun;
import org.springframework.beans.factory.annotation.Autowired;
import org.eclipse.slm.ansible_service.api.model.NamedSecretRef;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import org.eclipse.slm.resource_management.features.capabilities.model.ClusterCapabilityService;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobTargetDTO;
import org.eclipse.slm.resource_management.features.capabilities.model.Capability;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.ActionType;
import org.eclipse.slm.resource_management.common.remote_access.ConnectionType;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.AnsibleAction;
import org.eclipse.slm.resource_management.features.capabilities.providers.ServiceHoster;
import org.eclipse.slm.resource_management.features.capabilities.providers.ServiceHosterFilter;
import org.eclipse.slm.resource_management.service.client.ResourceManagementClientFactory;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.CapabilityServiceNotFoundException;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceJobRun;
import org.eclipse.slm.service_management.features.service_deployment.impl.jobs.ServiceJobRegistry;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancePersistence;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.eclipse.slm.common.restclient.feign.FeignResponseException;
import org.eclipse.slm.resource_management.common.target_runtime.ImageSelection;
import org.eclipse.slm.resource_management.common.target_runtime.ImageSelector;
import org.eclipse.slm.resource_management.common.target_runtime.TargetRuntime;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class AbstractServiceDeploymentHandler {

    private static final Logger LOG = LoggerFactory.getLogger(AbstractServiceDeploymentHandler.class);

    /** Name of the secret ref the Kubernetes playbooks read as {@code slm_secrets.refs.kubernetes_cluster}. */
    protected static final String KUBERNETES_CLUSTER_SECRET_REF = "kubernetes_cluster";

    /**
     * Secret ref of the kubeconfig of the Kubernetes cluster: Resource Management returns the path with the capability
     * service of the cluster. Only the owner group of the cluster can read it.
     */
    protected static NamedSecretRef kubernetesClusterSecretRef(ClusterCapabilityService cluster) {
        if (cluster.getVaultPath() == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Cluster [id='" + cluster.getServiceId() + "'] has no secrets with access data");
        }
        return new NamedSecretRef(KUBERNETES_CLUSTER_SECRET_REF, OwnerGroupVault.RESOURCES_ENGINE, cluster.getVaultPath());
    }

    protected final ResourceManagementClientFactory resourceManagementClientFactory;

    protected final ServiceInstancePersistence serviceInstancePersistence;

    protected final ServiceJobRegistry serviceJobRegistry;

    private ChangeControlGuard changeControlGuard;

    /** Optional: without a guard (e.g. in unit tests of the handlers) no change control check is done. */
    @Autowired(required = false)
    public void setChangeControlGuard(ChangeControlGuard changeControlGuard) {
        this.changeControlGuard = changeControlGuard;
    }

    public AbstractServiceDeploymentHandler(ResourceManagementClientFactory resourceManagementClientFactory,
                                            ServiceInstancePersistence serviceInstancePersistence,
                                            ServiceJobRegistry serviceJobRegistry) {
        this.resourceManagementClientFactory = resourceManagementClientFactory;
        this.serviceInstancePersistence = serviceInstancePersistence;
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
     * The action of the deployment capability for the job on the service hoster, with the runner image selected for
     * its targets (the device, or all members of a cluster) from the action's image variants, see
     * {@link ImageSelector}. Used by every job of a service (deploy, update, rollback, undeploy, check), so all of them
     * run with the same execution environment.
     *
     * @throws ResponseStatusException 409 with the reason if a target is not profiled yet (the probe is started, the
     *                                 user can retry once it is done) or no image of the action fits the targets
     */
    protected AnsibleAction getAnsibleDeployCapabilityAction(ActionType actionType, ServiceHoster serviceHoster,
                                                             JwtAuthenticationToken jwtAuthenticationToken) {
        var capability = serviceHoster.getCapabilityService().getCapability();
        var action = this.getAnsibleDeployCapabilityAction(actionType, capability);
        if (action.getImages() == null || action.getImages().isEmpty()) {
            return action;
        }
        List<UUID> resourceIds;
        if (serviceHoster.getCapabilityService() instanceof ClusterCapabilityService cluster) {
            resourceIds = clusterTargets(cluster, action).stream().map(AnsibleJobTargetDTO::resourceId).distinct()
                    .toList();
        } else {
            resourceIds = List.of(getResourceIdOfServiceHoster(serviceHoster));
        }
        var client = this.resourceManagementClientFactory.createWithBearerTokenAuth(
                jwtAuthenticationToken.getToken().getTokenValue()).targetRuntimes();
        var runtimes = new ArrayList<TargetRuntime>();
        var notProfiled = new ArrayList<UUID>();
        for (var resourceId : resourceIds) {
            try {
                var response = client.getTargetRuntime(resourceId);
                if (response != null && response.getBody() != null) {
                    runtimes.add(response.getBody());
                } else {
                    notProfiled.add(resourceId);
                }
            } catch (FeignResponseException e) {
                if (e.getStatusCode() != HttpStatus.NOT_FOUND.value()) {
                    throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "The target runtime of resource [id='"
                            + resourceId + "'] could not be read (HTTP " + e.getStatusCode() + ")");
                }
                notProfiled.add(resourceId);
            }
        }
        var selection = ImageSelector.select(action.getImage(), action.getImages(), runtimes, notProfiled);
        if (selection.status() == ImageSelection.Status.NOT_PROFILED) {
            for (var resourceId : notProfiled) {
                try {
                    client.probeTargetRuntime(resourceId);
                } catch (RuntimeException e) {
                    LOG.warn("Probe of resource [id='{}'] could not be started ({})", resourceId,
                            e.getClass().getSimpleName());
                }
            }
        }
        if (!selection.isRunnable()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, actionType + " with capability '"
                    + capability.getName() + "': " + selection.message());
        }
        return action.withSelectedImage(selection.image());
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
        this.checkChangeControl(jobRun, resourceId);
        this.serviceJobRegistry.submit(jobRun, userToken, action, resourceId, serviceName, vars);
    }

    /** Like the variant without secrets, with extra secret refs and secret variables (see {@link ServiceJobRegistry#submit}). */
    protected void runAnsibleCapabilityAction(String userToken, AnsibleAction action, UUID resourceId,
                                              String serviceName, Map<String, Object> vars,
                                              List<NamedSecretRef> secretRefs, Map<String, String> secretVars,
                                              ServiceJobRun jobRun) {
        this.checkChangeControl(jobRun, resourceId);
        this.serviceJobRegistry.submit(jobRun, userToken, action, resourceId, serviceName, vars, secretRefs, secretVars);
    }

    /**
     * Runs the action on the service hoster: on its resource for a device, on all members of the cluster (each in the
     * inventory group of its member type, e.g. {@code k3s_server}, {@code docker_manager}) for a cluster, as the
     * DEPLOY / UNDEPLOY playbooks of cluster capabilities address the members by these groups.
     *
     * @throws ResponseStatusException 409 if the cluster has no members
     */
    protected void runAnsibleCapabilityAction(String userToken, AnsibleAction action, ServiceHoster serviceHoster,
                                              String serviceName, Map<String, Object> vars,
                                              List<NamedSecretRef> secretRefs, Map<String, String> secretVars,
                                              ServiceJobRun jobRun) {
        if (serviceHoster.getCapabilityService() instanceof ClusterCapabilityService cluster) {
            this.checkChangeControl(jobRun, getResourceIdOfServiceHoster(serviceHoster));
            this.serviceJobRegistry.submitToTargets(jobRun, userToken, action, clusterTargets(cluster, action),
                    serviceName, vars, secretRefs, secretVars);
        } else {
            this.runAnsibleCapabilityAction(userToken, action, getResourceIdOfServiceHoster(serviceHoster),
                    serviceName, vars, secretRefs, secretVars, jobRun);
        }
    }

    /** The members of the cluster in a stable order, each in the inventory group of its member type. */
    /**
     * The hosts of a job on a cluster. An action that connects to no host (no remote access connection type like ssh,
     * only e.g. http: the playbook runs on localhost and talks to the cluster's API with the kubeconfig) has none: the
     * ansible_service would reject members it cannot connect to with the action's connection types. Such an action
     * also works on a cluster without members (an existing cluster added by its kubeconfig). Otherwise all members,
     * each in the inventory group of its member type.
     *
     * @throws ResponseStatusException 409 if the action needs hosts and the cluster has no members
     */
    static List<AnsibleJobTargetDTO> clusterTargets(ClusterCapabilityService cluster, AnsibleAction action) {
        var connectionTypes = action.getConnectionTypes();
        if (connectionTypes == null || connectionTypes.stream().noneMatch(ConnectionType::getRemoteAccess)) {
            return List.of();
        }
        var memberMapping = cluster.getMemberMapping();
        if (memberMapping == null || memberMapping.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Cluster '" + cluster.getServiceId() + "' has no members to run the service on");
        }
        return memberMapping.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(member -> AnsibleJobTargetDTO.of(member.getKey(), member.getValue()))
                .toList();
    }

    /**
     * Asks the {@link ChangeControlGuard} whether the operation may start a job on the resource: every job of a
     * deploy, update or undeploy passes here, so no path can skip the change control. Other job runs are not checked.
     *
     * @throws org.eclipse.slm.service_management.features.change_requests.api.guard.ChangeRequestRequiredException
     *         (409) if the resource is under change control and the operation is not part of an approved change
     *         request
     */
    protected void checkChangeControl(ServiceJobRun jobRun, UUID resourceId) {
        var action = changeRequestActionOf(jobRun);
        if (action != null && this.changeControlGuard != null) {
            this.changeControlGuard.check(new ServiceOperation(action, resourceId, jobRun.getServiceInstanceId(),
                    versionOf(jobRun)));
        }
    }

    /** The version a job run deploys or updates to; null for undeployments. */
    static UUID versionOf(ServiceJobRun jobRun) {
        if (jobRun instanceof DeploymentJobRun deploymentJobRun) {
            return deploymentJobRun.getServiceInstance() == null ? null
                    : deploymentJobRun.getServiceInstance().getServiceOfferingVersionId();
        } else if (jobRun instanceof UpdateJobRun updateJobRun) {
            return updateJobRun.getServiceOfferingVersion() == null ? null
                    : updateJobRun.getServiceOfferingVersion().getId();
        }
        return null;
    }

    /** Like {@link #checkChangeControl(ServiceJobRun, UUID)}, before the job run exists (e.g. before credentials are issued). */
    protected void checkChangeControl(ChangeRequestAction action, UUID resourceId, UUID serviceInstanceId) {
        if (this.changeControlGuard != null) {
            this.changeControlGuard.check(new ServiceOperation(action, resourceId, serviceInstanceId));
        }
    }

    static ChangeRequestAction changeRequestActionOf(ServiceJobRun jobRun) {
        if (jobRun instanceof DeploymentJobRun) {
            return ChangeRequestAction.DEPLOY;
        } else if (jobRun instanceof UpdateJobRun updateJobRun) {
            // a rollback passes change control (it only returns to a version that ran before)
            return updateJobRun.isRollback() ? ChangeRequestAction.ROLLBACK : ChangeRequestAction.UPDATE;
        } else if (jobRun instanceof UndeploymentJobRun) {
            return ChangeRequestAction.UNDEPLOY;
        }
        return null;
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

    /** Id of the resource (device) or cluster (cluster) the capability service of the hoster runs on. */
    protected static UUID getResourceIdOfServiceHoster(ServiceHoster serviceHoster) {
        return serviceHoster.getCapabilityService().getResourceId();
    }
}
