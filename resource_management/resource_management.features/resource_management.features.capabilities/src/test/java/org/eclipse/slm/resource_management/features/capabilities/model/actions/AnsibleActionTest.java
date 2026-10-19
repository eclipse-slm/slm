package org.eclipse.slm.resource_management.features.capabilities.model.actions;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.exc.InvalidTypeIdException;
import org.eclipse.slm.ansible_service.api.model.AnsibleActionDTO;
import org.eclipse.slm.ansible_service.api.model.ContainerResources;
import org.eclipse.slm.ansible_service.api.model.NamedSecretRef;
import org.eclipse.slm.ansible_service.api.model.VaultSecretRef;
import org.eclipse.slm.resource_management.common.actions.ActionParameter;
import org.eclipse.slm.resource_management.common.actions.ActionParameterType;
import org.eclipse.slm.resource_management.common.actions.LegacyActionTypeProblemHandler;
import org.eclipse.slm.resource_management.common.remote_access.ConnectionType;
import org.eclipse.slm.resource_management.features.capabilities.dto.CapabilityDTOApi;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AnsibleActionTest {

    private final ObjectMapper objectMapper = new ObjectMapper()
            .addHandler(new LegacyActionTypeProblemHandler());

    private static AnsibleAction fullAction() {
        var action = new AnsibleAction("https://github.com/eclipse-slm/slm-dc-docker", "1.0.6", "install.yml",
                EnumSet.of(ConnectionType.ssh, ConnectionType.WinSsh, ConnectionType.WinRM));
        action.setActionType(ActionType.INSTALL);
        action.setSkipable(true);
        action.setImage("ghcr.io/eclipse-slm/ansible-runner:1.0.0");
        action.setSecretRefs(List.of(new NamedSecretRef("registry", "kv", "registries/docker")));
        action.setRepoCredentialRef(new VaultSecretRef("kv", "git/slm"));
        action.setTimeoutMinutes(30);
        action.setResources(new ContainerResources(1.5, 512L));
        var parameter = new ActionParameter();
        parameter.setType(ActionParameterType.multiplechoice);
        parameter.setQuestionName("Version");
        parameter.setQuestionDescription("Version to install");
        parameter.setVariable("version");
        parameter.setChoices(List.of("1", "2"));
        parameter.setMin(1);
        parameter.setMax(2);
        parameter.setRequired(true);
        parameter.setDefault("1");
        action.setParameter(List.of(parameter));
        return action;
    }

    @Test
    void jsonRoundtripKeepsAllFields() throws Exception {
        var action = fullAction();

        var json = objectMapper.writeValueAsString(action);
        var read = (AnsibleAction) objectMapper.readValue(json, Action.class);

        assertThat(json).contains("\"actionClass\":\"AnsibleAction\"", "\"repo\":", "\"ref\":",
                "\"question_name\":\"Version\"", "\"question_description\":", "\"variable\":\"version\"");
        assertThat(json).doesNotContain("awxRepo", "awxBranch");
        assertThat(read).isEqualTo(action);
        assertThat(read.getRepo()).isEqualTo(action.getRepo());
        assertThat(read.getRef()).isEqualTo(action.getRef());
        assertThat(read.getPlaybook()).isEqualTo(action.getPlaybook());
        assertThat(read.getImage()).isEqualTo(action.getImage());
        assertThat(read.getActionType()).isEqualTo(ActionType.INSTALL);
        assertThat(read.getSkipable()).isTrue();
        assertThat(read.getConnectionTypes()).containsExactlyInAnyOrder(ConnectionType.ssh, ConnectionType.WinSsh, ConnectionType.WinRM);
        assertThat(read.getSecretRefs()).isEqualTo(action.getSecretRefs());
        assertThat(read.getRepoCredentialRef()).isEqualTo(action.getRepoCredentialRef());
        assertThat(read.getTokenAccess()).isFalse();
        assertThat(read.getTimeoutMinutes()).isEqualTo(30);
        assertThat(read.getResources()).isEqualTo(action.getResources());
        assertThat(read.getParameter()).isEqualTo(action.getParameter());
    }

    @Test
    void readsInitFileFormat() throws Exception {
        var json = """
                {
                  "actionClass": "AnsibleAction",
                  "actionType": "INSTALL",
                  "repo": "https://github.com/eclipse-slm/slm-dc-docker",
                  "ref": "1.0.6",
                  "playbook": "install.yml",
                  "skipable": true,
                  "connectionTypes": ["ssh", "WinSsh"]
                }
                """;

        var action = (AnsibleAction) objectMapper.readValue(json, Action.class);

        assertThat(action.getRepo()).isEqualTo("https://github.com/eclipse-slm/slm-dc-docker");
        assertThat(action.getRef()).isEqualTo("1.0.6");
        assertThat(action.getSecretRefs()).isEmpty();
        assertThat(action.getParameter()).isNull();
    }

    @Test
    void equalityUsesRepoRefAndPlaybook() {
        var a = new AnsibleAction("repo", "ref", "install.yml");
        var b = new AnsibleAction("repo", "ref", "install.yml");
        b.setTimeoutMinutes(5);
        assertThat(a).isEqualTo(b).hasSameHashCodeAs(b);
        assertThat(a).isNotEqualTo(new AnsibleAction("repo", "other", "install.yml"));
    }

    @Test
    void toDtoMapsAllFields() {
        var action = fullAction();

        var dto = action.toDto();

        assertThat(dto).isEqualTo(new AnsibleActionDTO(
                "https://github.com/eclipse-slm/slm-dc-docker",
                "1.0.6",
                "install.yml",
                "ghcr.io/eclipse-slm/ansible-runner:1.0.0",
                Set.of("ssh", "winssh", "winrm"),
                List.of(new NamedSecretRef("registry", "kv", "registries/docker")),
                new VaultSecretRef("kv", "git/slm"),
                false,
                30,
                new ContainerResources(1.5, 512L)));
    }

    @Test
    void toDtoMapsEveryConnectionTypeToLowercaseEnumName() {
        var action = new AnsibleAction("repo", "ref", "run.yml", EnumSet.allOf(ConnectionType.class));

        assertThat(action.toDto().connectionTypes())
                .containsExactlyInAnyOrder("ssh", "winssh", "winrm", "http", "tcp");
    }

    @Test
    void toDtoUsesDefaultTimeoutOnlyWhenActionHasNone() {
        var action = new AnsibleAction("repo", "ref", "run.yml");

        assertThat(action.toDto().timeoutMinutes()).isNull();
        assertThat(action.toDto(45).timeoutMinutes()).isEqualTo(45);

        action.setTimeoutMinutes(10);
        assertThat(action.toDto(45).timeoutMinutes()).isEqualTo(10);
    }

    @Test
    void toDtoOfMinimalActionHasEmptyCollections() {
        var dto = new AnsibleAction("repo", "ref", "run.yml").toDto();

        assertThat(dto.connectionTypes()).isEmpty();
        assertThat(dto.secretRefs()).isEmpty();
        assertThat(dto.repoCredentialRef()).isNull();
        assertThat(dto.image()).isNull();
        assertThat(dto.resources()).isNull();
    }

    @Test
    void legacyAwxActionIsRejectedWithClearMessage() {
        var json = """
                {"actionClass": "AwxAction", "awxRepo": "https://github.com/x/y", "awxBranch": "main", "playbook": "install.yml"}
                """;

        assertThatThrownBy(() -> objectMapper.readValue(json, Action.class))
                .isInstanceOf(InvalidTypeIdException.class)
                .hasMessageContaining("'AwxAction' is no longer supported")
                .hasMessageContaining("AnsibleAction")
                .hasMessageContaining("'repo'")
                .hasMessageContaining("'ref'");
    }

    @Test
    void legacyAwxActionInsideCapabilityIsRejectedWithClearMessage() {
        var json = """
                {
                  "capabilityClass": "DeploymentCapability",
                  "name": "Docker",
                  "actions": {
                    "INSTALL": {"actionClass": "AwxAction", "awxRepo": "r", "awxBranch": "b", "playbook": "install.yml"}
                  }
                }
                """;

        assertThatThrownBy(() -> objectMapper.readValue(json, CapabilityDTOApi.class))
                .isInstanceOf(InvalidTypeIdException.class)
                .hasMessageContaining("'AwxAction' is no longer supported");
    }

    @Test
    void otherUnknownActionClassesKeepTheDefaultError() {
        var json = """
                {"actionClass": "SomethingElse", "playbook": "install.yml"}
                """;

        assertThatThrownBy(() -> objectMapper.readValue(json, Action.class))
                .isInstanceOf(InvalidTypeIdException.class)
                .hasMessageContaining("SomethingElse")
                .hasMessageNotContaining("no longer supported");
    }

    @Test
    void capabilityDtoRoundtripWithAnsibleActions() throws Exception {
        var json = """
                {
                  "capabilityClass": "DeploymentCapability",
                  "name": "Docker",
                  "actions": {
                    "INSTALL": {"actionClass": "AnsibleAction", "repo": "r", "ref": "b", "playbook": "install.yml"}
                  }
                }
                """;

        var dto = objectMapper.readValue(json, CapabilityDTOApi.class);
        var reread = objectMapper.readValue(objectMapper.writeValueAsString(dto), CapabilityDTOApi.class);

        assertThat(reread.getActions()).isEqualTo(Map.of(ActionType.INSTALL, new AnsibleAction("r", "b", "install.yml")));
        var list = objectMapper.readValue("[" + json + "]", new TypeReference<List<CapabilityDTOApi>>() {});
        assertThat(list).hasSize(1);
    }
}
