package org.eclipse.slm.resource_management.features.device_capabilities;

import org.eclipse.slm.resource_management.features.capabilities.model.Capability;
import org.eclipse.slm.resource_management.features.capabilities.model.CapabilityType;
import org.eclipse.slm.resource_management.features.capabilities.model.DeploymentCapability;
import org.eclipse.slm.resource_management.features.capabilities.model.DeviceCapabilityService;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.*;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.AnsibleAction;
import org.eclipse.slm.resource_management.features.capabilities.model.CapabilityServiceStatus;

import java.util.*;

public class DeviceCapabilitiesVaultClientTestData {

    public static final String TEST_USER_ID = UUID.randomUUID().toString();
    public static final String TEST_GROUP_ID = "/users/" + TEST_USER_ID;

    public static final Capability deviceCapability = new DeploymentCapability(UUID.randomUUID());
    public static final String name = "Dummy";
    public static final String logo = "mdi-dummy";
    public static final List<CapabilityType> types = Arrays.asList(
            CapabilityType.SETUP,
            CapabilityType.DEPLOY
    );
    public static final AnsibleAction capabilityAction = new AnsibleAction("repo", "branch", "playbook");
    public static final Map<ActionType, Action> actions = Map.of(
            ActionType.INSTALL, capabilityAction,
            ActionType.UNINSTALL, capabilityAction,
            ActionType.DEPLOY, capabilityAction,
            ActionType.UNDEPLOY, capabilityAction
    );

    public static final List<ActionConfigParameter> capabilityConfigParameters = Arrays.asList(
            new ActionConfigParameter("username", "Username", "",
                    ActionConfigParameterValueType.STRING, "", ActionConfigParameterRequiredType.ALWAYS, false
            ),
            new ActionConfigParameter("password", "Password", "",
                    ActionConfigParameterValueType.STRING, "", ActionConfigParameterRequiredType.ALWAYS, true
            )
    );
    public static final Map<String, String> configParameters = Map.of("username", "user", "password", "pass");

    public static final DeviceCapabilityService deviceCapabilityService = new DeviceCapabilityService(
            UUID.randomUUID(),
            UUID.randomUUID(),
            deviceCapability,
            CapabilityServiceStatus.READY,
            false,
            configParameters
    );

    static {
        deviceCapability.setName(name);
        deviceCapability.setLogo(logo);
        deviceCapability.setType(types);
        deviceCapability.setActions(actions);
        deviceCapability.
                getActions()
                .get(ActionType.INSTALL)
                .setConfigParameters(capabilityConfigParameters);
    }
}
