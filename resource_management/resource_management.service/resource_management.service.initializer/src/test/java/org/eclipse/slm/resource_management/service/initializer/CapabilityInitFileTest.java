package org.eclipse.slm.resource_management.service.initializer;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.ActionType;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.AnsibleAction;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CapabilityInitFileTest {

    private static final String MIXED = """
            [
              {"repositoryUrl": "https://github.com/eclipse-slm/slm-dc-docker", "ref": "1.1.0"},
              {"repositoryUrl": "https://github.com/eclipse-slm/slm-dc-k3s", "ref": "1.1.0", "filePath": "sub/capability.json"},
              {
                "id": "2c8cafe5-1155-471c-9639-0db48ec249eb",
                "capabilityClass": "DeploymentCapability",
                "name": "Dummy",
                "playbookContract": "1.0",
                "actions": {
                  "INSTALL": {"actionClass": "AnsibleAction", "actionType": "INSTALL", "repo": "https://h/r",
                              "ref": "main", "playbook": "install.yml", "image": "ee:${slm.version}"}
                }
              }
            ]
            """;

    private static java.util.List<CapabilityInitEntry> parse(String content) throws IOException {
        return CapabilityInitFile.parse(content, Map.of(InitPlaceholders.SLM_VERSION, "1.5.0"), new ObjectMapper());
    }

    @Test
    void parsesReferencesAndInlineEntriesOfTheSameFile() throws IOException {
        var entries = parse(MIXED);

        assertThat(entries).hasSize(3);
        assertThat(entries.get(0)).isEqualTo(new CapabilityInitEntry.Reference(
                "https://github.com/eclipse-slm/slm-dc-docker", "1.1.0", null));
        assertThat(entries.get(1)).isEqualTo(new CapabilityInitEntry.Reference(
                "https://github.com/eclipse-slm/slm-dc-k3s", "1.1.0", "sub/capability.json"));
        var inline = ((CapabilityInitEntry.Inline) entries.get(2)).capability();
        assertThat(inline.getId()).isEqualTo(UUID.fromString("2c8cafe5-1155-471c-9639-0db48ec249eb"));
        assertThat(inline.getPlaybookContract()).isEqualTo("1.0");
        assertThat(((AnsibleAction) inline.getActions().get(ActionType.INSTALL)).getImage()).isEqualTo("ee:1.5.0");
    }

    @Test
    void rejectsReferenceWithoutRef() {
        assertThatThrownBy(() -> parse("[{\"repositoryUrl\": \"https://h/r\"}]")).isInstanceOf(IOException.class);
    }

    @Test
    void rejectsNonArray() {
        assertThatThrownBy(() -> parse("{}")).isInstanceOf(IOException.class);
    }

    @Test
    void parsesTheShippedFiles() throws IOException {
        for (var file : new String[] {"/init/capabilities.json", "/init-dev/capabilities.json"}) {
            try (var in = getClass().getResourceAsStream(file)) {
                assertThat(parse(new String(in.readAllBytes()))).isNotEmpty();
            }
        }
    }
}
