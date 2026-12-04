package org.eclipse.slm.resource_management.features.profiler.gitimport;

/**
 * Location of a profiler definition file in a git repository.
 *
 * @param repositoryUrl http(s) URL of the repository
 * @param branch        branch or tag (the profiler version, e.g. {@code 1.2.0}); blank means {@code main}
 * @param filePath      path of the file inside the repository; blank means {@code profiler.json}
 */
public record ProfilerGitImportRequest(String repositoryUrl, String branch, String filePath) {
}
