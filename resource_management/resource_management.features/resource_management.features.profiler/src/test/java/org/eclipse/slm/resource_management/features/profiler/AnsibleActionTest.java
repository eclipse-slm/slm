package org.eclipse.slm.resource_management.features.profiler;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.eclipse.slm.ansible_service.api.model.AnsibleActionDTO;
import org.eclipse.slm.ansible_service.api.model.ContainerResources;
import org.eclipse.slm.ansible_service.api.model.NamedSecretRef;
import org.eclipse.slm.ansible_service.api.model.VaultSecretRef;
import org.eclipse.slm.resource_management.common.actions.ActionParameter;
import org.eclipse.slm.resource_management.common.actions.ActionParameterType;
import org.eclipse.slm.resource_management.common.remote_access.ConnectionType;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class AnsibleActionTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    private static AnsibleAction fullAction() {
        var action = new AnsibleAction("https://github.com/eclipse-slm/slm-pr-ansible-facts", "1.1.0", "run.yml",
                EnumSet.of(ConnectionType.ssh, ConnectionType.WinRM));
        action.setActionType(ActionType.RUN);
        action.setImage("ghcr.io/eclipse-slm/ansible-runner:1.0.0");
        action.setSecretRefs(List.of(new NamedSecretRef("token", "kv", "profiler/token")));
        action.setRepoCredentialRef(new VaultSecretRef("kv", "git/slm"));
        action.setTimeoutMinutes(15);
        action.setResources(new ContainerResources(null, 256L));
        var parameter = new ActionParameter();
        parameter.setType(ActionParameterType.text);
        parameter.setQuestionName("Host");
        parameter.setQuestionDescription("Host to profile");
        parameter.setVariable("host");
        action.setParameter(List.of(parameter));
        return action;
    }

    @Test
    void jsonRoundtripKeepsAllFields() throws Exception {
        var action = fullAction();

        var json = objectMapper.writeValueAsString(action);
        var read = (AnsibleAction) objectMapper.readValue(json, Action.class);

        assertThat(json).contains("\"actionClass\":\"AnsibleAction\"", "\"repo\":", "\"ref\":", "\"question_name\":\"Host\"");
        assertThat(read).isEqualTo(action);
        assertThat(read.getImage()).isEqualTo(action.getImage());
        assertThat(read.getConnectionTypes()).containsExactlyInAnyOrder(ConnectionType.ssh, ConnectionType.WinRM);
        assertThat(read.getSecretRefs()).isEqualTo(action.getSecretRefs());
        assertThat(read.getRepoCredentialRef()).isEqualTo(action.getRepoCredentialRef());
        assertThat(read.getTimeoutMinutes()).isEqualTo(15);
        assertThat(read.getResources()).isEqualTo(action.getResources());
        assertThat(read.getParameter()).isEqualTo(action.getParameter());
    }

    @Test
    void toDtoMapsAllFields() {
        assertThat(fullAction().toDto()).isEqualTo(new AnsibleActionDTO(
                "https://github.com/eclipse-slm/slm-pr-ansible-facts",
                "1.1.0",
                "run.yml",
                "ghcr.io/eclipse-slm/ansible-runner:1.0.0",
                Set.of("ssh", "winrm"),
                List.of(new NamedSecretRef("token", "kv", "profiler/token")),
                new VaultSecretRef("kv", "git/slm"),
                false,
                15,
                new ContainerResources(null, 256L)));
    }

    @Test
    void toDtoUsesDefaultTimeoutOnlyWhenActionHasNone() {
        var action = new AnsibleAction("repo", "ref", "run.yml");
        assertThat(action.toDto(20).timeoutMinutes()).isEqualTo(20);
        action.setTimeoutMinutes(3);
        assertThat(action.toDto(20).timeoutMinutes()).isEqualTo(3);
    }
}
