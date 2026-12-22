package org.eclipse.slm.service_management.features.service_deployment.impl;

import org.eclipse.slm.ansible_service.api.messaging.AnsibleJobEventMessage;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobDTO;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus;
import org.eclipse.slm.ansible_service.api.model.JobCorrelation;
import org.eclipse.slm.resource_management.common.remote_access.ConnectionType;
import org.eclipse.slm.resource_management.features.capabilities.model.CapabilityServiceStatus;
import org.eclipse.slm.resource_management.features.capabilities.model.DeploymentCapability;
import org.eclipse.slm.resource_management.features.capabilities.model.ClusterCapabilityService;
import org.eclipse.slm.resource_management.features.capabilities.model.DeviceCapabilityService;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.ActionType;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.AnsibleAction;
import org.eclipse.slm.resource_management.features.capabilities.providers.ServiceHoster;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Test data shared by the tests of the service operations run as ansible jobs. */
public final class ServiceJobTestData {

    public static final String USER_TOKEN = "user-token-value";
    public static final String USER_UUID = "3b0f8a0e-5c1c-4f55-9a43-1f5b0d1e6a11";
    public static final String REPO = "https://github.com/eclipse-slm/docker";
    public static final int JOB_TIMEOUT_MINUTES = 15;
    public static final int STALE_GRACE_MINUTES = 90;

    private ServiceJobTestData() {
    }

    public static JwtAuthenticationToken jwt() {
        var jwt = Jwt.withTokenValue(USER_TOKEN).header("alg", "none").subject(USER_UUID)
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(300)).build();
        return new JwtAuthenticationToken(jwt, List.of(), "testUser");
    }

    public static DeploymentCapability capability(String name) {
        var capability = new DeploymentCapability(UUID.randomUUID());
        capability.setName(name);
        capability.setCapabilityClass("DeploymentCapability");
        capability.setConnection(ConnectionType.ssh);
        for (var actionType : List.of(ActionType.DEPLOY, ActionType.UPDATE, ActionType.UNDEPLOY, ActionType.CHECK)) {
            capability.getActions().put(actionType, new AnsibleAction(REPO, "main",
                    actionType.name().toLowerCase() + ".yml", Set.of(ConnectionType.WinSsh, ConnectionType.ssh)));
        }
        return capability;
    }

    public static ServiceHoster serviceHoster(DeploymentCapability capability, UUID resourceId, UUID capabilityServiceId) {
        var capabilityService = new DeviceCapabilityService(resourceId, capabilityServiceId, capability,
                CapabilityServiceStatus.READY, false, new HashMap<>());
        return new ServiceHoster(capabilityService);
    }

    /** Service hoster of a cluster with the given members (resource id -> member type). */
    public static ServiceHoster clusterServiceHoster(DeploymentCapability capability, UUID clusterId,
                                                     Map<UUID, String> members) {
        var capabilityService = new ClusterCapabilityService(UUID.randomUUID(), clusterId, capability,
                new HashMap<>(members), CapabilityServiceStatus.READY, false, new HashMap<>());
        capabilityService.setVaultPath("group/clusters/" + clusterId);
        return new ServiceHoster(capabilityService);
    }

    public static AnsibleJobDTO job(UUID id) {
        return new AnsibleJobDTO(id, USER_UUID, AnsibleJobStatus.PENDING, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null);
    }

    public static AnsibleJobEventMessage event(UUID jobId, AnsibleJobStatus status, String type, UUID instanceId) {
        return new AnsibleJobEventMessage(jobId, status, new JobCorrelation(type, instanceId.toString()), null, null,
                Map.of());
    }
}
