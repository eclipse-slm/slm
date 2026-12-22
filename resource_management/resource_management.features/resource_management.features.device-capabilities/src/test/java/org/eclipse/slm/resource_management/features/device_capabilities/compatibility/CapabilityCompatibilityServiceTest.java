package org.eclipse.slm.resource_management.features.device_capabilities.compatibility;

import org.eclipse.slm.resource_management.common.target_runtime.ImageSelection;
import org.eclipse.slm.resource_management.common.target_runtime.ImageSelector;
import org.eclipse.slm.resource_management.common.target_runtime.ImageVariant;
import org.eclipse.slm.resource_management.common.target_runtime.TargetRuntime;
import org.eclipse.slm.resource_management.common.target_runtime.TargetRuntimeService;
import org.eclipse.slm.resource_management.features.capabilities.CapabilitiesManager;
import org.eclipse.slm.resource_management.features.capabilities.model.DeploymentCapability;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.ActionType;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.AnsibleAction;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CapabilityCompatibilityServiceTest {

    private static final UUID RESOURCE = UUID.randomUUID();
    private static final List<ImageVariant> VARIANTS = List.of(
            new ImageVariant("ee:new", Map.of("python", List.of(">=3.9"))),
            new ImageVariant("ee:legacy", Map.of("python", List.of("2.7", ">=3.6,<3.9"))));

    private CapabilitiesManager capabilitiesManager;
    private Optional<TargetRuntime> runtime = Optional.empty();
    private CapabilityCompatibilityService service;

    @BeforeEach
    void setUp() {
        capabilitiesManager = mock(CapabilitiesManager.class);
        var targetRuntimeService = mock(TargetRuntimeService.class);
        when(targetRuntimeService.select(any(), any(), any())).thenAnswer(invocation -> ImageSelector.select(
                invocation.getArgument(0), invocation.getArgument(1), runtime.stream().toList(),
                runtime.isPresent() ? List.of() : List.of(RESOURCE)));
        service = new CapabilityCompatibilityService(capabilitiesManager, targetRuntimeService);
    }

    private static TargetRuntime python(String version) {
        return new TargetRuntime(RESOURCE, List.of(new TargetRuntime.PythonInterpreter("/usr/bin/python3", version)),
                null, null, null, null, null, null, null);
    }

    private static AnsibleAction action(ActionType type, String image, List<ImageVariant> images) {
        var action = new AnsibleAction("https://example.org/r.git", "1.0.0", type.name().toLowerCase() + ".yml");
        action.setActionType(type);
        action.setImage(image);
        action.setImages(images);
        return action;
    }

    private static DeploymentCapability capability(AnsibleAction... actions) {
        var capability = new DeploymentCapability();
        var map = new java.util.HashMap<ActionType, org.eclipse.slm.resource_management.features.capabilities.model.actions.Action>();
        for (var action : actions) {
            map.put(action.getActionType(), action);
        }
        capability.setActions(map);
        return capability;
    }

    @Test
    void capabilityWithoutVariantsIsAlwaysCompatible() {
        var capability = capability(action(ActionType.INSTALL, "ee:1", List.of()));
        when(capabilitiesManager.getCapabilities()).thenReturn(List.of(capability));

        assertThat(service.compatibilityOf(RESOURCE)).containsExactly(new CapabilityCompatibility(capability.getId(),
                ImageSelection.Status.UNCONSTRAINED, true, "ee:1", null));
    }

    @Test
    void notProfiledResource() {
        var capability = capability(action(ActionType.INSTALL, "ee:new", VARIANTS));
        when(capabilitiesManager.getCapabilities()).thenReturn(List.of(capability));

        var result = service.compatibilityOf(RESOURCE).get(0);
        assertThat(result.status()).isEqualTo(ImageSelection.Status.NOT_PROFILED);
        assertThat(result.compatible()).isFalse();
        assertThat(result.message()).contains("not profiled");
    }

    @Test
    void python36GetsTheLegacyImageOfInstall() {
        runtime = Optional.of(python("3.6.9"));
        var capability = capability(action(ActionType.DEPLOY, "ee:new", VARIANTS),
                action(ActionType.INSTALL, "ee:new", VARIANTS));
        when(capabilitiesManager.getCapabilities()).thenReturn(List.of(capability));

        assertThat(service.compatibilityOf(RESOURCE)).containsExactly(new CapabilityCompatibility(capability.getId(),
                ImageSelection.Status.SELECTED, true, "ee:legacy", null));
    }

    @Test
    void oneIncompatibleActionMakesTheCapabilityIncompatible() {
        runtime = Optional.of(python("3.6.9"));
        var capability = capability(action(ActionType.INSTALL, "ee:new", VARIANTS),
                action(ActionType.DEPLOY, "ee:new", List.of(VARIANTS.get(0))));
        when(capabilitiesManager.getCapabilities()).thenReturn(List.of(capability));

        var result = service.compatibilityOf(RESOURCE).get(0);
        assertThat(result.status()).isEqualTo(ImageSelection.Status.INCOMPATIBLE);
        assertThat(result.compatible()).isFalse();
        assertThat(result.image()).isNull();
    }

    @Test
    void python35IsIncompatible() {
        runtime = Optional.of(python("3.5.3"));
        var capability = capability(action(ActionType.INSTALL, "ee:new", VARIANTS));
        when(capabilitiesManager.getCapabilities()).thenReturn(List.of(capability));

        assertThat(service.compatibilityOf(RESOURCE).get(0).status()).isEqualTo(ImageSelection.Status.INCOMPATIBLE);
    }
}
