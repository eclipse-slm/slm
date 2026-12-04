package org.eclipse.slm.resource_management.service.initializer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.eclipse.slm.resource_management.features.profiler.ProfilerDTOApi;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Parses the profiler init file, a JSON array whose elements are either references
 * ({@code {"repositoryUrl": "...", "ref": "1.2.0", "filePath": "profiler.json"}}, filePath optional) or inline
 * profiler definitions, like the capabilities init file ({@link CapabilityInitFile}). Placeholders
 * ({@link InitPlaceholders}) are resolved before parsing.
 */
public final class ProfilerInitFile {

    private ProfilerInitFile() {
    }

    public static List<ProfilerInitEntry> parse(String content, Map<String, String> placeholders,
                                                ObjectMapper objectMapper) throws IOException {
        var tree = objectMapper.readTree(InitPlaceholders.resolve(content, placeholders));
        if (tree == null || !tree.isArray()) {
            throw new IOException("Profiler init file must contain a JSON array");
        }
        var entries = new ArrayList<ProfilerInitEntry>();
        var index = 0;
        for (JsonNode element : tree) {
            if (!element.isObject()) {
                throw new IOException("Entry " + index + " of the profiler init file is not an object");
            }
            if (element.has(CapabilityInitFile.REPOSITORY_URL)) {
                var repositoryUrl = text(element, CapabilityInitFile.REPOSITORY_URL);
                var ref = text(element, "ref");
                if (repositoryUrl == null || ref == null) {
                    throw new IOException("Reference entry " + index + " needs a repositoryUrl and a ref");
                }
                entries.add(new ProfilerInitEntry.Reference(repositoryUrl, ref, text(element, "filePath")));
            } else {
                entries.add(new ProfilerInitEntry.Inline(objectMapper.treeToValue(element, ProfilerDTOApi.class)));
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
