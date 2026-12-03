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
    void shippedCapabilitiesUseTheImageOfTheirCapabilityTagOrTheDefault() throws IOException {
        for (var file : new String[] {"/init/capabilities.json", "/init-dev/capabilities.json"}) {
            try (var in = getClass().getResourceAsStream(file)) {
                var resolved = InitPlaceholders.resolve(new String(in.readAllBytes()),
                        Map.of(InitPlaceholders.SLM_VERSION, "9.9.9"));
                var tree = new ObjectMapper().readTree(resolved);
                for (var capability : tree) {
                    for (var action : capability.get("actions")) {
                        if ("AnsibleAction".equals(action.path("actionClass").asText()) && action.has("image")) {
                            // the image of a capability is built by its repository and tagged like the playbooks
                            var image = action.path("image").asText();
                            var ref = action.path("ref").asText();
                            assertTrue(image.startsWith("ghcr.io/eclipse-slm/ansible-ee-") && image.endsWith(":" + ref),
                                    "unexpected image '" + image + "' in " + capability.path("name").asText() + " of " + file);
                        }
                    }
                }
            }
        }
    }
}
