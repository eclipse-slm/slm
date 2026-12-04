package org.eclipse.slm.resource_management.service.initializer;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InitPlaceholdersTest {

    @Test
    void replacesSlmVersionEverywhere() {
        var content = "{\"a\":\"ghcr.io/eclipse-slm/ansible-ee-docker:${slm.version}\",\"b\":\"x:${slm.version}\"}";
        var result = InitPlaceholders.resolve(content, Map.of(InitPlaceholders.SLM_VERSION, "1.5.0-RELEASE"));
        assertEquals("{\"a\":\"ghcr.io/eclipse-slm/ansible-ee-docker:1.5.0-RELEASE\",\"b\":\"x:1.5.0-RELEASE\"}", result);
    }

    @Test
    void leavesUnknownPlaceholdersUntouched() {
        assertEquals("a ${other} b", InitPlaceholders.resolve("a ${other} b", Map.of(InitPlaceholders.SLM_VERSION, "1")));
    }

    @Test
    void shippedInitFilesReferenceTheCapabilityRepositoriesOrDefineValidInlineEntries() throws IOException {
        for (var file : new String[] {"/init/capabilities.json", "/init-dev/capabilities.json"}) {
            try (var in = getClass().getResourceAsStream(file)) {
                var resolved = InitPlaceholders.resolve(new String(in.readAllBytes()),
                        Map.of(InitPlaceholders.SLM_VERSION, "9.9.9"));
                var tree = new ObjectMapper().readTree(resolved);
                for (var entry : tree) {
                    if (entry.has("repositoryUrl")) {
                        assertTrue(entry.path("repositoryUrl").asText().startsWith("https://github.com/eclipse-slm/"),
                                "unexpected repository in " + file + ": " + entry);
                        // references point to a release tag (MAJOR.MINOR.PATCH), not to a branch
                        assertTrue(entry.path("ref").asText().matches("\\d+\\.\\d+\\.\\d+"),
                                "unexpected ref in " + file + ": " + entry);
                        continue;
                    }
                    // inline entries (development only) need an id and a playbook contract
                    assertTrue(entry.hasNonNull("id"), "inline entry without id in " + file);
                    assertEquals("1.0", entry.path("playbookContract").asText(),
                            "inline entry without playbook contract in " + file);
                }
            }
        }
    }

    @Test
    void productionInitFileOnlyContainsReferences() throws IOException {
        try (var in = getClass().getResourceAsStream("/init/capabilities.json")) {
            var tree = new ObjectMapper().readTree(in);
            assertEquals(6, tree.size());
            for (var entry : tree) {
                assertTrue(entry.has("repositoryUrl"), "inline entry in init/capabilities.json: " + entry);
            }
        }
    }
}
