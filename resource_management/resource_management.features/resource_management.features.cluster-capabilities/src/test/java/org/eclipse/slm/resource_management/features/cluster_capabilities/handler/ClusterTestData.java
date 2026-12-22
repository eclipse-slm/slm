package org.eclipse.slm.resource_management.features.cluster_capabilities.handler;

import org.eclipse.slm.ansible_service.api.messaging.AnsibleJobEventMessage;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobDTO;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobErrorCode;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus;
import org.eclipse.slm.ansible_service.api.model.JobCorrelation;
import org.eclipse.slm.resource_management.common.remote_access.ConnectionType;
import org.eclipse.slm.resource_management.features.capabilities.model.ClusterCapabilityService;
import org.eclipse.slm.resource_management.features.cluster_capabilities.model.ClusterCreateRequest;
import org.eclipse.slm.resource_management.features.capabilities.model.ClusterMemberType;
import org.eclipse.slm.resource_management.features.capabilities.model.CapabilityServiceStatus;
import org.eclipse.slm.resource_management.features.capabilities.model.DeploymentCapability;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.ActionConfigParameter;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.ActionConfigParameterRequiredType;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.ActionConfigParameterValueType;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.ActionType;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.AnsibleAction;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

final class ClusterTestData {

    static final String USER_TOKEN = "user-token-value";
    static final String USER_UUID = "user-1";
    static final String REPO = "https://github.com/eclipse-slm/k3s";
    static final String REF = "main";
    static final String KUBE_CONF_PARAMETER = "kubeconfig";
    static final int JOB_TIMEOUT_MINUTES = 15;
    static final int STALE_GRACE_MINUTES = 90;

    static final String KUBE_CONF = """
            apiVersion: v1
            kind: Config
            current-context: default
            clusters:
            - name: k3s-cluster
              cluster:
                server: https://10.0.0.1:6443
            users:
            - name: k3s-admin
              user:
                token: abc
            contexts:
            - name: default
              context:
                cluster: k3s-cluster
                user: k3s-admin
            """;

    /** Id of the Vault group of the owner group "/owner-group". */
    static final String VAULT_GROUP_ID = "00000000-0000-0000-0000-0000000000aa";

    private ClusterTestData() {
    }

    static DeploymentCapability capability() {
        var capability = new DeploymentCapability(UUID.randomUUID());
        capability.setName("K3s");
        capability.setCapabilityClass("DeploymentCapability");
        capability.setConnection(ConnectionType.ssh);
        capability.setClusterMemberTypes(List.of(new ClusterMemberType("worker", "Worker", 0, true)));
        var install = new AnsibleAction(REPO, REF, "install.yml", Set.of(ConnectionType.WinSsh, ConnectionType.ssh));
        install.setConfigParameters(List.of(
                new ActionConfigParameter(KUBE_CONF_PARAMETER, "Kube config", "", ActionConfigParameterValueType.KUBE_CONF,
                        "", ActionConfigParameterRequiredType.SKIP, true)));
        capability.getActions().put(ActionType.INSTALL, install);
        capability.getActions().put(ActionType.UNINSTALL, new AnsibleAction(REPO, REF, "uninstall.yml", Set.of(ConnectionType.ssh)));
        capability.getActions().put(ActionType.SCALE_UP, new AnsibleAction(REPO, REF, "scale-up.yml", Set.of(ConnectionType.ssh)));
        capability.getActions().put(ActionType.SCALE_DOWN, new AnsibleAction(REPO, REF, "scale-down.yml", Set.of(ConnectionType.ssh)));
        return capability;
    }

    static ClusterCapabilityService clusterService(DeploymentCapability capability) {
        var service = new ClusterCapabilityService(UUID.randomUUID(), UUID.randomUUID(), capability, new HashMap<>(),
                CapabilityServiceStatus.INSTALL, false, new HashMap<>());
        service.setVaultPath(vaultPath(service));
        return service;
    }

    static String vaultPath(ClusterCapabilityService service) {
        return VAULT_GROUP_ID + "/clusters/" + service.getServiceId();
    }

    static ClusterCreateRequest createRequest(DeploymentCapability capability, boolean skipInstall) {
        var request = new ClusterCreateRequest(capability.getId());
        request.setSkipInstall(skipInstall);
        request.setFullPathOwnerGroupId("/owner-group");
        return request;
    }

    static JwtAuthenticationToken jwt() {
        var jwt = Jwt.withTokenValue(USER_TOKEN).header("alg", "none").subject(USER_UUID).claim("scope", "x").build();
        return new JwtAuthenticationToken(jwt);
    }

    static AnsibleJobDTO job(UUID id) {
        return new AnsibleJobDTO(id, USER_UUID, AnsibleJobStatus.PENDING, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null);
    }

    static AnsibleJobDTO job(UUID id, AnsibleJobStatus status) {
        return new AnsibleJobDTO(id, USER_UUID, status, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null);
    }

    static AnsibleJobEventMessage event(UUID jobId, AnsibleJobStatus status, String correlationType,
                                        ClusterCapabilityService service, Map<String, Object> artifactData) {
        return new AnsibleJobEventMessage(jobId, status, new JobCorrelation(correlationType, service.getServiceId().toString()),
                status == AnsibleJobStatus.FAILED ? AnsibleJobErrorCode.PLAYBOOK_FAILED : null,
                status == AnsibleJobStatus.FAILED ? "task failed" : null, artifactData);
    }
}
