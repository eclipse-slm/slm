package org.eclipse.slm.resource_management.service.initializer;

import org.eclipse.slm.resource_management.features.profiler.ProfilerDTOApi;
import org.eclipse.slm.resource_management.features.profiler.ProfilerRestApi;
import org.eclipse.slm.resource_management.features.profiler.gitimport.ProfilerGitImportRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

/**
 * Creates or updates the profilers of the init file in Resource Management. References are imported through the git
 * import endpoint and then stored; inline entries are stored directly. Storing a profiler whose id exists updates it
 * (the definitions carry fixed ids). Failed entries are retried (see {@link RetryingInitRunner}).
 */
public class ProfilerInitRunner extends RetryingInitRunner<ProfilerInitEntry> {

    private static final Logger LOG = LoggerFactory.getLogger(ProfilerInitRunner.class);

    private final ProfilerRestApi profilerApi;
    private final RepositoryUrlRewriter rewriter;

    public ProfilerInitRunner(ProfilerRestApi profilerApi, RepositoryUrlRewriter rewriter,
                              List<ProfilerInitEntry> entries) {
        super("profiler", entries);
        this.profilerApi = profilerApi;
        this.rewriter = rewriter;
    }

    @Override
    protected String describe(ProfilerInitEntry entry) {
        return entry.describe();
    }

    @Override
    protected void apply(ProfilerInitEntry entry) {
        ProfilerDTOApi profiler;
        if (entry instanceof ProfilerInitEntry.Reference reference) {
            var repositoryUrl = rewriter.rewrite(reference.repositoryUrl());
            if (!repositoryUrl.equals(reference.repositoryUrl())) {
                LOG.info("Importing profiler from {}@{} (rewritten from {})", repositoryUrl, reference.ref(),
                        reference.repositoryUrl());
            } else {
                LOG.info("Importing profiler from {}@{}", repositoryUrl, reference.ref());
            }
            var response = profilerApi.importProfilerFromGit(
                    new ProfilerGitImportRequest(repositoryUrl, reference.ref(), reference.filePath()));
            if (response == null || !response.getStatusCode().is2xxSuccessful() || response.getBody() == null) {
                throw new IllegalStateException("Import returned " + (response == null ? "no response" : response.getStatusCode()));
            }
            profiler = response.getBody();
        } else {
            profiler = ((ProfilerInitEntry.Inline) entry).profiler();
        }

        var response = profilerApi.createProfiler(profiler);
        if (response == null || !response.getStatusCode().is2xxSuccessful()) {
            throw new IllegalStateException("Storing profiler '" + profiler.getName() + "' returned "
                    + (response == null ? "no response" : response.getStatusCode()));
        }
        LOG.info("Profiler '{}' ({}) created or updated from {}", profiler.getName(), profiler.getId(), entry.describe());
    }
}
