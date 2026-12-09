package org.eclipse.slm.resource_management.features.cluster_capabilities.handler;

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
     * Submits the UNINSTALL action of the cluster.
     *
     * @throws ResponseStatusException if the ansible_service rejected the job (see {@link ClusterJobRegistry#submit})
     */
    public ClusterJob createClusterJob(JwtAuthenticationToken jwtAuthenticationToken, ClusterCapabilityService clusterCapabilityService
    ) {
        var clusterJob = new ClusterJob(ClusterJob.CORRELATION_TYPE_DELETE, clusterCapabilityService,
                KeycloakTokenUtil.getUserUuid(jwtAuthenticationToken));

        AnsibleAction uninstallAction =
                (AnsibleAction) clusterCapabilityService.getCapability().getActions().get(ActionType.UNINSTALL);

        Map<String, Object> vars = new HashMap<>();
        vars.put("resource_id", clusterCapabilityService.getServiceId().toString());
        vars.put("service_name", clusterCapabilityService.getServiceName());

        // The cluster members are the hosts of the job
        this.clusterJobRegistry.submit(clusterJob, KeycloakTokenUtil.getToken(jwtAuthenticationToken), uninstallAction,
                ClusterTargets.ofMembers(clusterCapabilityService), vars, null);

        return clusterJob;
    }

    /**
     * @throws ResponseStatusException 409 while a create or scale job runs on the cluster: deleting would remove the
     *                                 cluster under the running job and leave its members half set up
     */
    private void delete(JwtAuthenticationToken jwtAuthenticationToken, ClusterCapabilityService clusterCapabilityService
    ) {
        if (this.clusterJobRegistry.isRunning(clusterCapabilityService.getServiceId().toString(),
                ClusterJob.CORRELATION_TYPE_CREATE, ClusterJob.CORRELATION_TYPE_SCALE)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Cluster '" + clusterCapabilityService.getServiceId()
                    + "' cannot be deleted while it is being created or scaled");
        }
        createClusterJob(
                jwtAuthenticationToken,
                clusterCapabilityService
        );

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
                null)
        );
    }
}
