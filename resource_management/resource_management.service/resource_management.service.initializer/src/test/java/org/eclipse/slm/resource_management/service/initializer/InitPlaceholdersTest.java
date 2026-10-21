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
    void shippedCapabilitiesResolveToValidJsonWithVersionedImages() throws IOException {
        try (var in = getClass().getResourceAsStream("/init/capabilities.json")) {
            var raw = new String(in.readAllBytes());
            assertTrue(raw.contains("${slm.version}"));
            var resolved = InitPlaceholders.resolve(raw, Map.of(InitPlaceholders.SLM_VERSION, "9.9.9"));
            assertTrue(!resolved.contains("${slm.version}"));
            var tree = new ObjectMapper().readTree(resolved);
            for (var capability : tree) {
                for (var action : capability.get("actions")) {
                    if ("AnsibleAction".equals(action.path("actionClass").asText())) {
                        var image = action.path("image").asText();
                        assertTrue(image.startsWith("ghcr.io/eclipse-slm/ansible-ee-") && image.endsWith(":9.9.9"),
                                "unexpected image '" + image + "' in " + capability.path("name").asText());
                    }
                }
            }
        }
    }
}
