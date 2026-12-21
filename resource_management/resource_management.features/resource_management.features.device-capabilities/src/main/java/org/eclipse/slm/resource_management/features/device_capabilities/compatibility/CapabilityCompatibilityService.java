package org.eclipse.slm.resource_management.features.device_capabilities.compatibility;

import org.eclipse.slm.resource_management.common.target_runtime.ImageSelection;
import org.eclipse.slm.resource_management.common.target_runtime.TargetRuntimeService;
import org.eclipse.slm.resource_management.features.capabilities.CapabilitiesManager;
import org.eclipse.slm.resource_management.features.capabilities.model.Capability;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.ActionType;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.AnsibleAction;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Tells for every capability whether its Ansible actions can run on a resource, from the resource's target runtime. */
@Service
public class CapabilityCompatibilityService {

    private final CapabilitiesManager capabilitiesManager;
    private final TargetRuntimeService targetRuntimeService;

    public CapabilityCompatibilityService(CapabilitiesManager capabilitiesManager,
                                          TargetRuntimeService targetRuntimeService) {
        this.capabilitiesManager = capabilitiesManager;
        this.targetRuntimeService = targetRuntimeService;
    }

    public List<CapabilityCompatibility> compatibilityOf(UUID resourceId) {
        var result = new ArrayList<CapabilityCompatibility>();
        for (var capability : capabilitiesManager.getCapabilities()) {
            result.add(compatibility(capability, resourceId));
        }
        return result;
    }

    /**
     * Every Ansible action of the capability has to be able to run: the first one that cannot decides the result
     * (INSTALL first). Compatible capabilities report the image of their INSTALL action, or of their first action.
     */
    CapabilityCompatibility compatibility(Capability capability, UUID resourceId) {
        var actions = capability.getActions().entrySet().stream()
                .filter(entry -> entry.getValue() instanceof AnsibleAction)
                .sorted(Comparator.comparing((Map.Entry<ActionType, ?> entry) -> entry.getKey() != ActionType.INSTALL)
                        .thenComparing(Map.Entry::getKey))
                .map(entry -> (AnsibleAction) entry.getValue())
                .toList();
        ImageSelection first = null;
        for (var action : actions) {
            var selection = targetRuntimeService.select(action.getImage(), action.getImages(), List.of(resourceId));
            if (!selection.isRunnable()) {
                return new CapabilityCompatibility(capability.getId(), selection.status(), false, null,
                        selection.message());
            }
            if (first == null) {
                first = selection;
            }
        }
        if (first == null) {
            return new CapabilityCompatibility(capability.getId(), ImageSelection.Status.UNCONSTRAINED, true, null, null);
        }
        return new CapabilityCompatibility(capability.getId(), first.status(), true, first.image(), null);
    }
}
