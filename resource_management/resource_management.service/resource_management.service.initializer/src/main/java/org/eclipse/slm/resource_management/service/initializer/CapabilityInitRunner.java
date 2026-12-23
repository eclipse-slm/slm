package org.eclipse.slm.resource_management.service.initializer;

import org.eclipse.slm.resource_management.features.capabilities.CapabilitiesRestApi;
import org.eclipse.slm.resource_management.features.capabilities.dto.CapabilityDTOApi;
import org.eclipse.slm.resource_management.features.capabilities.gitimport.CapabilityGitImportRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

/**
 * Creates or updates the capabilities of the init file in Resource Management. References are imported through the
 * git import endpoint (same checks as an import in the UI) and then stored; inline entries are stored directly.
 * Storing a capability whose id exists updates it. Failed entries are retried (see {@link RetryingInitRunner}).
 */
public class CapabilityInitRunner extends RetryingInitRunner<CapabilityInitEntry> {

    private static final Logger LOG = LoggerFactory.getLogger(CapabilityInitRunner.class);

    private final CapabilitiesRestApi capabilitiesApi;
    private final RepositoryUrlRewriter rewriter;

    public CapabilityInitRunner(CapabilitiesRestApi capabilitiesApi, RepositoryUrlRewriter rewriter,
                                List<CapabilityInitEntry> entries) {
        super("capability", entries);
        this.capabilitiesApi = capabilitiesApi;
        this.rewriter = rewriter;
    }

    @Override
    protected String describe(CapabilityInitEntry entry) {
        return entry.describe();
    }

    @Override
    protected void apply(CapabilityInitEntry entry) throws Exception {
        CapabilityDTOApi capability;
        if (entry instanceof CapabilityInitEntry.Reference reference) {
            var repositoryUrl = rewriter.rewrite(reference.repositoryUrl());
            if (!repositoryUrl.equals(reference.repositoryUrl())) {
                LOG.info("Importing capability from {}@{} (rewritten from {})", repositoryUrl, reference.ref(),
                        reference.repositoryUrl());
            } else {
                LOG.info("Importing capability from {}@{}", repositoryUrl, reference.ref());
            }
            var response = capabilitiesApi.importCapabilityFromGit(
                    new CapabilityGitImportRequest(repositoryUrl, reference.ref(), reference.filePath()));
            if (response == null || !response.getStatusCode().is2xxSuccessful() || response.getBody() == null) {
                throw new IllegalStateException("Import returned " + (response == null ? "no response" : response.getStatusCode()));
            }
            capability = response.getBody();
        } else {
            capability = ((CapabilityInitEntry.Inline) entry).capability();
        }

        var response = capabilitiesApi.createCapability(capability);
        if (response == null || !response.getStatusCode().is2xxSuccessful()) {
            throw new IllegalStateException("Storing capability '" + capability.getName() + "' returned "
                    + (response == null ? "no response" : response.getStatusCode()));
        }
        LOG.info("Capability '{}' ({}) created or updated from {}", capability.getName(), capability.getId(),
                entry.describe());
    }
}
