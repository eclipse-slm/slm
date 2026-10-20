package org.eclipse.slm.resource_management.features.capabilities.clusters.handler;

import org.eclipse.slm.common.consul.client.ConsulClientFactory;
import org.eclipse.slm.common.consul.model.exceptions.ConsulLoginFailedException;
import org.eclipse.slm.common.keycloak.config.MultiTenantKeycloakRegistration;
import org.eclipse.slm.common.utils.keycloak.KeycloakTokenUtil;
import org.eclipse.slm.common.vault.client.VaultClientFactory;
import org.eclipse.slm.notification_service.messaging.NotificationEventMessage;
import org.eclipse.slm.notification_service.messaging.NotificationMessageSender;
import org.eclipse.slm.notification_service.model.NotificationCategory;
import org.eclipse.slm.notification_service.model.NotificationEventType;
import org.eclipse.slm.notification_service.model.NotificationSubCategory;
import org.eclipse.slm.resource_management.common.remote_access.RemoteAccessManager;
import org.eclipse.slm.resource_management.features.capabilities.clusters.MultiHostCapabilitiesConsulClient;
import org.eclipse.slm.resource_management.features.capabilities.clusters.MultiHostCapabilityService;
import org.eclipse.slm.resource_management.features.capabilities.model.CapabilityServiceStatus;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.ActionType;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.AnsibleAction;
import org.eclipse.slm.resource_management.features.capabilities.persistence.CapabilitiesConsulClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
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

    /** Vault policy of the job runner that got read access to the secrets of the cluster. */
    private final String jobRunnerPolicyName;

    public ClusterDeleteFunctions(
            NotificationMessageSender notificationMessageSender,
            MultiTenantKeycloakRegistration multiTenantKeycloakRegistration,
            ConsulClientFactory consulClientFactory,
            CapabilitiesConsulClient capabilitiesConsulClient,
            MultiHostCapabilitiesConsulClient multiHostCapabilitiesConsulClient,
            VaultClientFactory vaultClientFactory,
            RemoteAccessManager remoteAccessManager,
            ClusterJobRegistry clusterJobRegistry,
            @Value("${vault.policy.job-runner:awx}") String jobRunnerPolicyName) {
        super(
                notificationMessageSender,
                multiTenantKeycloakRegistration,
                consulClientFactory,
                capabilitiesConsulClient,
                multiHostCapabilitiesConsulClient,
                vaultClientFactory,
                remoteAccessManager);
        this.clusterJobRegistry = clusterJobRegistry;
        this.jobRunnerPolicyName = jobRunnerPolicyName;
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
        vars.put("resource_id", multiHostCapabilityService.getId());
        vars.put("service_name", multiHostCapabilityService.getServiceName());

        // The cluster is no resource with remote access: no resourceId / serviceName for the job
        this.clusterJobRegistry.submit(clusterJob, KeycloakTokenUtil.getToken(jwtAuthenticationToken), uninstallAction,
                null, vars);

        return clusterJob;
    }

    private void delete(JwtAuthenticationToken jwtAuthenticationToken, MultiHostCapabilityService multiHostCapabilityService
    ) throws ConsulLoginFailedException {
        createClusterJob(
                jwtAuthenticationToken,
                multiHostCapabilityService
        );

        multiHostCapabilityService.setStatus(CapabilityServiceStatus.UNINSTALL);
        multiHostCapabilitiesConsulClient.updateMultiHostCapabilityService(
                multiHostCapabilityService
        );
    }

    public void delete(JwtAuthenticationToken jwtAuthenticationToken, UUID consulServiceUuid
    ) throws ConsulLoginFailedException {
        Optional<MultiHostCapabilityService> service = multiHostCapabilitiesConsulClient.getMultiHostCapabilityServiceOfUser(
                consulServiceUuid
        );

        if(service.isPresent()) {
            this.delete(jwtAuthenticationToken, service.get());
        }
    }

    /**
     * Removes the secrets, Vault policy / group and the Consul representation of the cluster after its UNINSTALL job
     * succeeded and notifies the user.
     */
    public void completeDelete(ClusterJob clusterJob) {
        var multiHostCapabilityService = clusterJob.getMultiHostCapabilityService();

        // Remove read access of the job runner policy for the secrets of the cluster
        String resourceId = multiHostCapabilityService.getId().toString();
        this.vaultAdminClient.acl().removeRuleFromPolicy(
                this.jobRunnerPolicyName,
                "resources/data/"+ resourceId
        );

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

        // Delete cluster representation in consul
        try {
            multiHostCapabilitiesConsulClient.removeMultiHostCapabilityService(
                    multiHostCapabilityService.getServiceId()
            );
        } catch (ConsulLoginFailedException e) {
            LOG.error("Failed to delete MultiHostCapabilityService [id = '"+multiHostCapabilityService.getId()+"'] due to login error");
        }

        this.notificationMessageSender.sendMessage(new NotificationEventMessage(
                clusterJob.getUserUuid(),
                NotificationCategory.RESOURCES,
                NotificationSubCategory.CLUSTER,
                NotificationEventType.DELETED,
                null)
        );
    }
}
