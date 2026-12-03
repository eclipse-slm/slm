package org.eclipse.slm.resource_management.features.capabilities.clusters.handler;

import org.eclipse.slm.common.keycloak.config.KeycloakAdminClient;
import org.eclipse.slm.common.keycloak.config.MultiTenantKeycloakRegistration;
import org.eclipse.slm.common.utils.keycloak.KeycloakTokenUtil;
import org.eclipse.slm.common.vault.client.VaultClientFactory;
import org.eclipse.slm.notification_service.messaging.NotificationEventMessage;
import org.eclipse.slm.notification_service.messaging.NotificationMessageSender;
import org.eclipse.slm.notification_service.model.NotificationCategory;
import org.eclipse.slm.notification_service.model.NotificationEventType;
import org.eclipse.slm.notification_service.model.NotificationSubCategory;
import org.eclipse.slm.common.access.AccessControlService;
import org.eclipse.slm.resource_management.common.remote_access.RemoteAccessManager;
import org.eclipse.slm.resource_management.common.resources.ResourceJpaRepository;
import org.eclipse.slm.resource_management.features.capabilities.clusters.MultiHostCapabilityService;
import org.eclipse.slm.resource_management.features.capabilities.model.CapabilityServiceStatus;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.ActionType;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.AnsibleAction;
import org.eclipse.slm.resource_management.features.capabilities.persistence.MultiHostCapabilityServicePersistence;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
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

    private final KeycloakAdminClient keycloakAdminClient;

    public ClusterDeleteFunctions(
            NotificationMessageSender notificationMessageSender,
            MultiTenantKeycloakRegistration multiTenantKeycloakRegistration,
            MultiHostCapabilityServicePersistence multiHostCapabilityServicePersistence,
            ResourceJpaRepository resourceJpaRepository,
            AccessControlService accessControlService,
            VaultClientFactory vaultClientFactory,
            RemoteAccessManager remoteAccessManager,
            ClusterJobRegistry clusterJobRegistry,
            KeycloakAdminClient keycloakAdminClient) {
        super(
                notificationMessageSender,
                multiTenantKeycloakRegistration,
                multiHostCapabilityServicePersistence,
                resourceJpaRepository,
                accessControlService,
                vaultClientFactory,
                remoteAccessManager);
        this.clusterJobRegistry = clusterJobRegistry;
        this.keycloakAdminClient = keycloakAdminClient;
    }

    /**
     * Submits the UNINSTALL action of the cluster.
     *
     * @throws ResponseStatusException if the ansible_service rejected the job (see {@link ClusterJobRegistry#submit})
     */
    public ClusterJob createClusterJob(JwtAuthenticationToken jwtAuthenticationToken, MultiHostCapabilityService multiHostCapabilityService
    ) {
        var clusterJob = new ClusterJob(ClusterJob.CORRELATION_TYPE_DELETE, multiHostCapabilityService,
                KeycloakTokenUtil.getUserUuid(jwtAuthenticationToken));

        AnsibleAction uninstallAction =
                (AnsibleAction) multiHostCapabilityService.getCapability().getActions().get(ActionType.UNINSTALL);

        Map<String, Object> vars = new HashMap<>();
        vars.put("resource_id", multiHostCapabilityService.getServiceId().toString());
        vars.put("service_name", multiHostCapabilityService.getServiceName());

        // The cluster members are the hosts of the job
        this.clusterJobRegistry.submit(clusterJob, KeycloakTokenUtil.getToken(jwtAuthenticationToken), uninstallAction,
                ClusterTargets.ofMembers(multiHostCapabilityService), vars, null);

        return clusterJob;
    }

    private void delete(JwtAuthenticationToken jwtAuthenticationToken, MultiHostCapabilityService multiHostCapabilityService
    ) {
        createClusterJob(
                jwtAuthenticationToken,
                multiHostCapabilityService
        );

        multiHostCapabilityService.setStatus(CapabilityServiceStatus.UNINSTALL);
        multiHostCapabilityServicePersistence.update(
                multiHostCapabilityService
        );
    }

    public void delete(JwtAuthenticationToken jwtAuthenticationToken, UUID clusterServiceId
    ) {
        Optional<MultiHostCapabilityService> service = multiHostCapabilityServicePersistence.getById(
                clusterServiceId
        );

        if(service.isPresent()) {
            this.delete(jwtAuthenticationToken, service.get());
        }
    }

    /**
     * Removes the secrets, Vault policy / group and the DB representation of the cluster after its UNINSTALL job
     * succeeded and notifies the user.
     */
    public void completeDelete(ClusterJob clusterJob) {
        var multiHostCapabilityService = clusterJob.getMultiHostCapabilityService();

        String resourceId = multiHostCapabilityService.getServiceId().toString();

        // Delete secret from KV engine
        this.vaultAdminClient.kv("resources").deleteSecretFromKvEngine(resourceId);

        // remove policy
        this.vaultAdminClient.acl().deletePolicy(
                "policy_resource_" + resourceId
        );
        // remove group
        this.vaultAdminClient.acl().deleteGroupByName(
                "group_resource_" + resourceId
        );
        // remove Keycloak role (and with it its assignments)
        this.keycloakAdminClient.deleteRealmRole("resource_" + resourceId);

        // Delete cluster representation from DB (and its access policy)
        multiHostCapabilityServicePersistence.delete(
                multiHostCapabilityService.getServiceId()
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
