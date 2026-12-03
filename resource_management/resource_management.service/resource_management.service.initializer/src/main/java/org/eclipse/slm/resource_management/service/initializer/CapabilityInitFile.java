package org.eclipse.slm.resource_management.service.initializer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.eclipse.slm.resource_management.features.capabilities.dto.CapabilityDTOApi;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Parses the capabilities init file, a JSON array whose elements are either references
 * ({@code {"repositoryUrl": "...", "ref": "1.1.0", "filePath": "capability.json"}}, filePath optional) or inline
 * capability definitions. Placeholders ({@link InitPlaceholders}) are resolved before parsing.
 */
public final class CapabilityInitFile {

    static final String REPOSITORY_URL = "repositoryUrl";

    private CapabilityInitFile() {
    }

    public static List<CapabilityInitEntry> parse(String content, Map<String, String> placeholders,
                                                  ObjectMapper objectMapper) throws IOException {
        var tree = objectMapper.readTree(InitPlaceholders.resolve(content, placeholders));
        if (tree == null || !tree.isArray()) {
            throw new IOException("Capabilities init file must contain a JSON array");
        }
        var entries = new ArrayList<CapabilityInitEntry>();
        var index = 0;
        for (JsonNode element : tree) {
            if (!element.isObject()) {
                throw new IOException("Entry " + index + " of the capabilities init file is not an object");
            }
            if (element.has(REPOSITORY_URL)) {
                var repositoryUrl = text(element, REPOSITORY_URL);
                var ref = text(element, "ref");
                if (repositoryUrl == null || ref == null) {
                    throw new IOException("Reference entry " + index + " needs a repositoryUrl and a ref");
                }
                entries.add(new CapabilityInitEntry.Reference(repositoryUrl, ref, text(element, "filePath")));
            } else {
                entries.add(new CapabilityInitEntry.Inline(objectMapper.treeToValue(element, CapabilityDTOApi.class)));
            }
            index++;
        }
        return entries;
    }

    private static String text(JsonNode node, String field) {
        var value = node.get(field);
        return value == null || !value.isTextual() || value.asText().isBlank() ? null : value.asText().trim();
    }
}
