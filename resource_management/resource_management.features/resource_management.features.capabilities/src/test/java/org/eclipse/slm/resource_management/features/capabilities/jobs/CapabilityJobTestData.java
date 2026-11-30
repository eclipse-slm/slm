package org.eclipse.slm.resource_management.features.capabilities.jobs;

import org.eclipse.slm.resource_management.common.remote_access.ConnectionType;
import org.eclipse.slm.resource_management.features.capabilities.model.CapabilityService;
import org.eclipse.slm.resource_management.features.capabilities.model.CapabilityServiceStatus;
import org.eclipse.slm.resource_management.features.capabilities.model.DeploymentCapability;
import org.eclipse.slm.resource_management.features.capabilities.model.SingleHostCapabilityService;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.ActionConfigParameter;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.ActionConfigParameterRequiredType;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.ActionConfigParameterValueType;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.ActionType;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.AnsibleAction;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;

final class CapabilityJobTestData {

    static final String USER_TOKEN = "user-token-value";
    static final String REPO = "https://github.com/eclipse-slm/dc-docker";
    static final String REF = "main";

    private CapabilityJobTestData() {
    }

    static DeploymentCapability capability() {
        var capability = new DeploymentCapability(UUID.randomUUID());
        capability.setName("Docker");
        capability.setCapabilityClass("DeploymentCapability");
        capability.setConnection(ConnectionType.ssh);
        var install = new AnsibleAction(REPO, REF, "install.yml", Set.of(ConnectionType.ssh, ConnectionType.WinSsh));
        install.setConfigParameters(List.of(
                new ActionConfigParameter("username", "Username", "", ActionConfigParameterValueType.STRING, "",
                        ActionConfigParameterRequiredType.ALWAYS, false),
                new ActionConfigParameter("password", "Password", "", ActionConfigParameterValueType.STRING, "",
                        ActionConfigParameterRequiredType.ALWAYS, true)));
        capability.getActions().put(ActionType.INSTALL, install);
        capability.getActions().put(ActionType.UNINSTALL, new AnsibleAction(REPO, REF, "uninstall.yml", Set.of(ConnectionType.ssh)));
        return capability;
    }

    static SingleHostCapabilityService capabilityService(DeploymentCapability capability, UUID resourceId, boolean managed) {
        return new SingleHostCapabilityService(resourceId, UUID.randomUUID(), capability, CapabilityServiceStatus.INSTALL,
                managed, new HashMap<>());
    }

    static CapabilityJob job(UUID resourceId, UUID capabilityId, CapabilityJobState state) {
        var job = new CapabilityJob(UUID.randomUUID(), resourceId, capabilityId, false);
        job.setState(state);
        return job;
    }

    static JwtAuthenticationToken jwt() {
        var jwt = Jwt.withTokenValue(USER_TOKEN).header("alg", "none").subject("user-1").claim("scope", "x").build();
        return new JwtAuthenticationToken(jwt);
    }
}
