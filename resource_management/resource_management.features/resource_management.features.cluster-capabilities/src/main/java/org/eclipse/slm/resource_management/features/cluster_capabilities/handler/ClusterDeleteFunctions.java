package org.eclipse.slm.resource_management.features.cluster_capabilities.handler;

import org.eclipse.slm.resource_management.common.jobguard.DelayedJobToken;
import org.eclipse.slm.resource_management.features.cluster_capabilities.ScaleUpOperation;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobTargetDTO;
import org.eclipse.slm.common.keycloak.config.MultiTenantKeycloakRegistration;
import org.eclipse.slm.common.utils.keycloak.KeycloakTokenUtil;
import org.eclipse.slm.vault.client.VaultClientFactory;
import org.eclipse.slm.notification_service.messaging.NotificationEventMessage;
import org.eclipse.slm.notification_service.messaging.NotificationMessageSender;
import org.eclipse.slm.notification_service.model.NotificationCategory;
import org.eclipse.slm.notification_service.model.NotificationEventType;
import org.eclipse.slm.notification_service.model.NotificationSubCategory;
import org.eclipse.slm.common.access.AccessControlService;
import org.eclipse.slm.resource_management.common.remote_access.RemoteAccessManager;
import org.eclipse.slm.resource_management.common.resources.ResourceJpaRepository;
import org.eclipse.slm.resource_management.features.capabilities.model.ClusterCapabilityService;
import org.eclipse.slm.resource_management.features.capabilities.model.CapabilityServiceStatus;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.ActionType;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.AnsibleAction;
import org.eclipse.slm.resource_management.features.capabilities.persistence.ClusterCapabilityServicePersistence;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.*;

/**
 * Deletes clusters. The UNINSTALL action runs as job of the ansible_service (correlation
 * {@link ClusterJob#CORRELATION_TYPE_DELETE}); {@link ClusterJobEventHandler} calls {@link #completeDelete} after a
 * successful job.
 */
@Component
public class ClusterDeleteFunctions extends AbstractClusterFunctions {

    private final static Logger LOG = LoggerFactory.getLogger(ClusterDeleteFunctions.class);

    private final ClusterJobRegistry clusterJobRegistry;


    public ClusterDeleteFunctions(
            NotificationMessageSender notificationMessageSender,
            MultiTenantKeycloakRegistration multiTenantKeycloakRegistration,
            ClusterCapabilityServicePersistence clusterCapabilityServicePersistence,
            ResourceJpaRepository resourceJpaRepository,
            AccessControlService accessControlService,
            VaultClientFactory vaultClientFactory,
            RemoteAccessManager remoteAccessManager,
            ClusterJobRegistry clusterJobRegistry) {
        super(
                notificationMessageSender,
                multiTenantKeycloakRegistration,
                clusterCapabilityServicePersistence,
                resourceJpaRepository,
                accessControlService,
                vaultClientFactory,
                remoteAccessManager);
        this.clusterJobRegistry = clusterJobRegistry;
    }

    /**
     * Submits the UNINSTALL action of the cluster on its members.
     *
     * @throws ResponseStatusException if the ansible_service rejected the job (see {@link ClusterJobRegistry#submit})
     */
    public ClusterJob createClusterJob(JwtAuthenticationToken jwtAuthenticationToken, ClusterCapabilityService clusterCapabilityService
    ) {
        return createClusterJob(jwtAuthenticationToken, clusterCapabilityService,
                ClusterTargets.ofMembers(clusterCapabilityService));
    }

    private ClusterJob createClusterJob(JwtAuthenticationToken jwtAuthenticationToken,
                                        ClusterCapabilityService clusterCapabilityService,
                                        List<AnsibleJobTargetDTO> targets) {
        var clusterJob = new ClusterJob(ClusterJob.CORRELATION_TYPE_DELETE, clusterCapabilityService,
                DelayedJobToken.userIdOf(jwtAuthenticationToken));

        AnsibleAction uninstallAction =
                (AnsibleAction) clusterCapabilityService.getCapability().getActions().get(ActionType.UNINSTALL);

        Map<String, Object> vars = new HashMap<>();
        vars.put("resource_id", clusterCapabilityService.getServiceId().toString());
        vars.put("service_name", clusterCapabilityService.getServiceName());

        this.clusterJobRegistry.submit(clusterJob, jwtAuthenticationToken, uninstallAction,
                targets, vars, null);

        return clusterJob;
    }

    /**
     * A create or scale job still running on the cluster is canceled first, and the UNINSTALL job starts after it has
     * ended (see {@link ClusterJobRegistry#cancelRunningOperation}). After a canceled scale up the resource that was
     * being added is a target of the UNINSTALL job too, as it may already be partly set up.
     *
     * @throws ResponseStatusException 409 if the running job cannot be canceled by this user or has not ended in time
     */
    private void delete(JwtAuthenticationToken jwtAuthenticationToken, ClusterCapabilityService clusterCapabilityService
    ) {
        var canceled = this.clusterJobRegistry.cancelRunningOperation(
                clusterCapabilityService.getServiceId().toString(), KeycloakTokenUtil.getToken(jwtAuthenticationToken),
                ClusterJob.CORRELATION_TYPE_CREATE, ClusterJob.CORRELATION_TYPE_SCALE);

        var targets = canceled
                .map(ClusterJob::getScaleOperation)
                .filter(ScaleUpOperation.class::isInstance)
                .map(ScaleUpOperation.class::cast)
                .map(scaleUp -> ClusterTargets.ofScale(clusterCapabilityService, scaleUp.getResourceId(),
                        scaleUp.getClusterMemberType().getName()))
                .orElseGet(() -> ClusterTargets.ofMembers(clusterCapabilityService));
        createClusterJob(jwtAuthenticationToken, clusterCapabilityService, targets);

        clusterCapabilityService.setStatus(CapabilityServiceStatus.UNINSTALL);
        clusterCapabilityServicePersistence.update(
                clusterCapabilityService
        );
    }

    public void delete(JwtAuthenticationToken jwtAuthenticationToken, UUID clusterServiceId
    ) {
        Optional<ClusterCapabilityService> service = clusterCapabilityServicePersistence.getById(
                clusterServiceId
        );

        if(service.isPresent()) {
            this.delete(jwtAuthenticationToken, service.get());
        }
    }

    /**
     * Removes a FAILED cluster from SLM without its UNINSTALL job: for a cluster that cannot be uninstalled, e.g.
     * because its members are unreachable. What the cluster installed on reachable members stays there.
     *
     * @throws ResponseStatusException 409 if the cluster is not FAILED or an operation is running on it
     */
    public void forceDelete(JwtAuthenticationToken jwtAuthenticationToken, UUID clusterServiceId) {
        var service = clusterCapabilityServicePersistence.getById(clusterServiceId);
        if (service.isEmpty()) {
            return;
        }
        var cluster = service.get();
        if (cluster.getStatus() != CapabilityServiceStatus.FAILED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Cluster [id='" + clusterServiceId
                    + "'] is " + cluster.getStatus() + ": only a FAILED cluster can be deleted without uninstalling it");
        }
        if (this.clusterJobRegistry.isRunning(clusterServiceId.toString(), ClusterJob.CORRELATION_TYPE_CREATE,
                ClusterJob.CORRELATION_TYPE_SCALE, ClusterJob.CORRELATION_TYPE_DELETE)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Cluster [id='" + clusterServiceId
                    + "'] has a running operation");
        }
        LOG.warn("Force delete of cluster [id='{}']: removed from SLM without uninstalling it on its members {}",
                clusterServiceId, cluster.getMemberMapping() == null ? "[]" : cluster.getMemberMapping().keySet());
        this.completeDelete(new ClusterJob(ClusterJob.CORRELATION_TYPE_DELETE, cluster,
                DelayedJobToken.userIdOf(jwtAuthenticationToken)));
    }

    /**
     * Removes the secrets, the Vault policy and the DB representation of the cluster after its UNINSTALL job
     * succeeded and notifies the user.
     */
    public void completeDelete(ClusterJob clusterJob) {
        var clusterCapabilityService = clusterJob.getClusterCapabilityService();

        String resourceId = clusterCapabilityService.getServiceId().toString();

        // Delete secret from KV engine
        this.vaultAdminClient.kv("resources").deleteSecretFromKvEngine(resourceId);

        // remove the policy (and with it the access of the owner group)
        this.vaultAdminClient.acl().deletePolicy(
                ClusterCreateFunctions.secretsPolicyName(clusterCapabilityService.getServiceId())
        );

        // Delete cluster representation from DB (and its access policy)
        clusterCapabilityServicePersistence.delete(
                clusterCapabilityService.getServiceId()
        );

        this.notificationMessageSender.sendMessage(new NotificationEventMessage(
                clusterJob.getUserUuid(),
                NotificationCategory.RESOURCES,
                NotificationSubCategory.CLUSTER,
                NotificationEventType.DELETED,
                ClusterNotifications.payload(clusterCapabilityService))
        );
    }
}
