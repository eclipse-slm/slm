package org.eclipse.slm.resource_management.service.initializer;

import java.util.Map;

/**
 * Replaces placeholders of the form {@code ${name}} in init files (e.g. {@code ${slm.version}} in the image of an
 * AnsibleAction, so that capability images follow the release version). Unknown placeholders are left untouched.
 */
public final class InitPlaceholders {

    public static final String SLM_VERSION = "slm.version";

    private InitPlaceholders() {}

    public static String resolve(String content, Map<String, String> values) {
        var result = content;
        for (var entry : values.entrySet()) {
            result = result.replace("${" + entry.getKey() + "}", entry.getValue());
        }
        return result;
    }
}
