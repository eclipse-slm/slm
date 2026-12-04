package org.eclipse.slm.resource_management.service.initializer;

import org.eclipse.slm.resource_management.features.profiler.ProfilerDTOApi;

/**
 * Entry of the profiler init file: either a reference to a profiler definition in a git repository (imported through
 * the git import of Resource Management) or an inline profiler definition (for development and tests).
 */
public sealed interface ProfilerInitEntry {

    /** Human-readable description for log messages. */
    String describe();

    /**
     * @param repositoryUrl repository containing the profiler definition
     * @param ref           tag or branch, the profiler version (e.g. {@code 1.2.0})
     * @param filePath      path of the definition in the repository; null means {@code profiler.json}
     */
    record Reference(String repositoryUrl, String ref, String filePath) implements ProfilerInitEntry {
        @Override
        public String describe() {
            return repositoryUrl + "@" + ref + (filePath == null || filePath.isBlank() ? "" : " (" + filePath + ")");
        }
    }

    record Inline(ProfilerDTOApi profiler) implements ProfilerInitEntry {
        @Override
        public String describe() {
            return "'" + profiler.getName() + "' (" + profiler.getId() + ")";
        }
    }
}
