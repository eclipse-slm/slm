package org.eclipse.slm.resource_management.features.capabilities;

import org.eclipse.slm.ansible_service.api.PlaybookContract;
import org.eclipse.slm.resource_management.features.capabilities.exceptions.InvalidPlaybookContractException;
import org.eclipse.slm.resource_management.common.exceptions.InvalidActionDefinitionException;
import org.eclipse.slm.resource_management.common.remote_access.ConnectionType;
import org.eclipse.slm.resource_management.features.capabilities.model.DeploymentCapability;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.ActionType;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.AnsibleAction;
import org.eclipse.slm.resource_management.features.capabilities.persistence.CapabilityJpaRepository;
import org.eclipse.slm.resource_management.features.capabilities.persistence.CapabilityServiceQueryService;
import org.eclipse.slm.resource_management.features.capabilities.persistence.MultiHostCapabilityServicePersistence;
import org.eclipse.slm.resource_management.features.capabilities.persistence.SingleHostCapabilityServicePersistence;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class CapabilitiesManagerTest {

    private CapabilityServiceQueryService capabilityServiceQueryService;
    private SingleHostCapabilityServicePersistence singleHostCapabilityServicePersistence;
    private MultiHostCapabilityServicePersistence multiHostCapabilityServicePersistence;
    private CapabilityJpaRepository capabilityJpaRepository;
    private CapabilitiesManager capabilitiesManager;

    @BeforeEach
    void setUp() {
        capabilityServiceQueryService = mock(CapabilityServiceQueryService.class);
        singleHostCapabilityServicePersistence = mock(SingleHostCapabilityServicePersistence.class);
        multiHostCapabilityServicePersistence = mock(MultiHostCapabilityServicePersistence.class);
        capabilityJpaRepository = mock(CapabilityJpaRepository.class);
        capabilitiesManager = new CapabilitiesManager(capabilityServiceQueryService, singleHostCapabilityServicePersistence,
                multiHostCapabilityServicePersistence, capabilityJpaRepository);
    }

    private static AnsibleAction validAction() {
        var action = new AnsibleAction("https://github.com/eclipse-slm/slm-dc-docker.git", "1.0.0", "install.yml",
                Set.of(ConnectionType.ssh));
        action.setTimeoutMinutes(30);
        return action;
    }

    private static DeploymentCapability capabilityWith(AnsibleAction action) {
        var capability = new DeploymentCapability();
        capability.setName("Docker");
        capability.setPlaybookContract(PlaybookContract.VERSION);
        capability.getActions().put(ActionType.INSTALL, validAction());
        capability.getActions().put(ActionType.UNINSTALL, action);
        return capability;
    }

    @Test
    void addCapabilityPersistsValidCapabilityWithoutExternalCalls() throws Exception {
        var action = validAction();
        action.setTimeoutMinutes(null);
        var capability = capabilityWith(action);

        capabilitiesManager.addCapability(capability);

        verify(capabilityJpaRepository).save(capability);
        verifyNoMoreInteractions(capabilityJpaRepository);
        verifyNoInteractions(capabilityServiceQueryService, singleHostCapabilityServicePersistence,
                multiHostCapabilityServicePersistence);
    }

    @Test
    void addCapabilityAcceptsBoundaryValues() throws Exception {
        var action = validAction();
        action.setRepo("r".repeat(1000));
        action.setRef("r".repeat(255));
        action.setPlaybook("playbooks/" + "p".repeat(245));
        action.setTimeoutMinutes(240);
        var capability = capabilityWith(action);

        capabilitiesManager.addCapability(capability);

        verify(capabilityJpaRepository).save(capability);
    }

    static Stream<Arguments> invalidActions() {
        return Stream.of(
                invalid("empty connectionTypes", a -> a.setConnectionTypes(new java.util.HashSet<>()), "connectionTypes"),
                invalid("blank repo", a -> a.setRepo(" "), "repo"),
                invalid("empty repo", a -> a.setRepo(""), "repo"),
                invalid("too long repo", a -> a.setRepo("r".repeat(1001)), "repo"),
                invalid("repo with whitespace", a -> a.setRepo("https://host/a b.git"), "repo"),
                invalid("blank ref", a -> a.setRef(""), "ref"),
                invalid("too long ref", a -> a.setRef("r".repeat(256)), "ref"),
                invalid("ref starting with dash", a -> a.setRef("--upload-pack=x"), "ref"),
                invalid("blank playbook", a -> a.setPlaybook("  "), "playbook"),
                invalid("too long playbook", a -> a.setPlaybook("p".repeat(256)), "playbook"),
                invalid("playbook with ..", a -> a.setPlaybook("../install.yml"), "playbook"),
                invalid("playbook with nested ..", a -> a.setPlaybook("a/../../install.yml"), "playbook"),
                invalid("absolute playbook", a -> a.setPlaybook("/etc/install.yml"), "playbook"),
                invalid("playbook with backslash", a -> a.setPlaybook("a\\install.yml"), "playbook"),
                invalid("playbook starting with dash", a -> a.setPlaybook("-install.yml"), "playbook"),
                invalid("timeout 0", a -> a.setTimeoutMinutes(0), "timeoutMinutes"),
                invalid("negative timeout", a -> a.setTimeoutMinutes(-5), "timeoutMinutes"),
                invalid("timeout above 240", a -> a.setTimeoutMinutes(241), "timeoutMinutes")
        );
    }

    private static Arguments invalid(String name, Consumer<AnsibleAction> change, String field) {
        return Arguments.of(name, change, field);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidActions")
    void addCapabilityRejectsInvalidAction(String name, Consumer<AnsibleAction> change, String field) {
        var action = validAction();
        change.accept(action);
        var capability = capabilityWith(action);

        assertThatThrownBy(() -> capabilitiesManager.addCapability(capability))
                .isInstanceOf(InvalidActionDefinitionException.class)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("UNINSTALL")
                .hasMessageContaining(field);

        verify(capabilityJpaRepository, never()).save(any());
        verifyNoInteractions(capabilityServiceQueryService, singleHostCapabilityServicePersistence,
                multiHostCapabilityServicePersistence);
    }

    @Test
    void rejectionMessageDoesNotEchoTheRepoUrl() {
        var action = validAction();
        action.setRepo("https://user:secret@host/repo .git");
        var capability = capabilityWith(action);

        assertThatThrownBy(() -> capabilitiesManager.addCapability(capability))
                .isInstanceOf(InvalidActionDefinitionException.class)
                .message().doesNotContain("secret");
    }

    @Test
    void addCapabilityRejectsMissingAction() {
        var capability = new DeploymentCapability();
        capability.setName("Docker");
        capability.getActions().put(ActionType.INSTALL, null);

        assertThatThrownBy(() -> capabilitiesManager.addCapability(capability))
                .isInstanceOf(InvalidActionDefinitionException.class)
                .hasMessageContaining("INSTALL");
        verify(capabilityJpaRepository, never()).save(any());
    }

    @Test
    void addCapabilityRejectsMissingPlaybookContract() {
        var capability = capabilityWith(validAction());
        capability.setPlaybookContract(null);

        assertThatThrownBy(() -> capabilitiesManager.addCapability(capability))
                .isInstanceOf(InvalidPlaybookContractException.class)
                .hasMessageContaining("declares no playbookContract")
                .satisfies(e -> assertThat(((InvalidPlaybookContractException) e).getStatusCode().value()).isEqualTo(422));
        verify(capabilityJpaRepository, never()).save(any());
    }

    @Test
    void addCapabilityRejectsIncompatiblePlaybookContract() {
        var capability = capabilityWith(validAction());
        capability.setPlaybookContract("2.0");

        assertThatThrownBy(() -> capabilitiesManager.addCapability(capability))
                .isInstanceOf(InvalidPlaybookContractException.class)
                .hasMessageContaining("2.0")
                .hasMessageContaining("up to " + PlaybookContract.VERSION);
        verify(capabilityJpaRepository, never()).save(any());
    }

    @Test
    void addCapabilityWithoutAnsibleActionsNeedsNoPlaybookContract() throws Exception {
        var capability = new DeploymentCapability();
        capability.setName("Plain");

        capabilitiesManager.addCapability(capability);

        verify(capabilityJpaRepository).save(capability);
    }

    @Test
    void invalidActionDefinitionIsMappedToBadRequest() {
        var responseStatus = AnnotatedElementUtils.findMergedAnnotation(InvalidActionDefinitionException.class,
                ResponseStatus.class);

        assertThat(responseStatus).isNotNull();
        assertThat(responseStatus.code()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void deleteCapabilityRemovesServicesAndEntityOnly() throws Exception {
        var capability = capabilityWith(validAction());
        when(capabilityJpaRepository.findById(capability.getId())).thenReturn(Optional.of(capability));

        assertThat(capabilitiesManager.deleteCapability(capability.getId())).isTrue();

        verify(singleHostCapabilityServicePersistence).removeCapabilityServiceFromAllResources(capability);
        verify(capabilityJpaRepository).delete(capability);
        verifyNoInteractions(capabilityServiceQueryService, multiHostCapabilityServicePersistence);
    }

    @Test
    void deleteUnknownCapabilityReturnsFalse() throws Exception {
        var id = java.util.UUID.randomUUID();
        when(capabilityJpaRepository.findById(id)).thenReturn(Optional.empty());

        assertThat(capabilitiesManager.deleteCapability(id)).isFalse();
        verifyNoInteractions(singleHostCapabilityServicePersistence);
    }
}
