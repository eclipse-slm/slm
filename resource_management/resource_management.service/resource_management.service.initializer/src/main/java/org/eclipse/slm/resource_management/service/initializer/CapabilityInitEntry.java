package org.eclipse.slm.resource_management.service.initializer;

import org.eclipse.slm.resource_management.features.capabilities.dto.CapabilityDTOApi;

/**
 * Entry of the capabilities init file: either a reference to a capability definition in a git repository (imported
 * through the git import of Resource Management) or an inline capability definition (for development and tests).
 */
public sealed interface CapabilityInitEntry {

    /** Human-readable description for log messages. */
    String describe();

    /**
     * @param repositoryUrl repository containing the capability definition
     * @param ref           tag or branch, the capability version (e.g. {@code 1.1.0})
     * @param filePath      path of the definition in the repository; null means {@code capability.json}
     */
    record Reference(String repositoryUrl, String ref, String filePath) implements CapabilityInitEntry {
        @Override
        public String describe() {
            return repositoryUrl + "@" + ref + (filePath == null || filePath.isBlank() ? "" : " (" + filePath + ")");
        }
    }

    record Inline(CapabilityDTOApi capability) implements CapabilityInitEntry {
        @Override
        public String describe() {
            return "'" + capability.getName() + "' (" + capability.getId() + ")";
        }
    }
}
