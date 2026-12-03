package org.eclipse.slm.resource_management.service.initializer;

import org.eclipse.slm.resource_management.features.capabilities.CapabilitiesRestApi;
import org.eclipse.slm.resource_management.features.capabilities.dto.CapabilityDTOApi;
import org.eclipse.slm.resource_management.features.capabilities.gitimport.CapabilityGitImportRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Creates or updates the capabilities of the init file in Resource Management. References are imported through the
 * git import endpoint (same checks as an import in the UI) and then stored; inline entries are stored directly.
 * Storing a capability whose id exists updates it. Entries that fail (Resource Management or the repository not
 * reachable, file missing, validation) are logged and retried every {@code retryInterval} until all succeeded; they
 * never stop the other entries.
 */
public class CapabilityInitRunner {

    private static final Logger LOG = LoggerFactory.getLogger(CapabilityInitRunner.class);

    private final CapabilitiesRestApi capabilitiesApi;
    private final RepositoryUrlRewriter rewriter;
    private final List<CapabilityInitEntry> pending;
    private final CompletableFuture<Void> completion = new CompletableFuture<>();
    private int attempt = 0;

    public CapabilityInitRunner(CapabilitiesRestApi capabilitiesApi, RepositoryUrlRewriter rewriter,
                                List<CapabilityInitEntry> entries) {
        this.capabilitiesApi = capabilitiesApi;
        this.rewriter = rewriter;
        this.pending = new ArrayList<>(entries);
    }

    /**
     * Runs the first attempt right away and retries the failed entries every {@code retryInterval} on
     * {@code executor} until all succeeded; {@link #completion()} completes then.
     */
    public void start(ScheduledExecutorService executor, Duration retryInterval) {
        executor.execute(() -> runAndReschedule(executor, retryInterval));
    }

    private void runAndReschedule(ScheduledExecutorService executor, Duration retryInterval) {
        if (runPendingOnce()) {
            return;
        }
        LOG.warn("{} capability init entr{} failed; retrying in {}", pending.size(),
                pending.size() == 1 ? "y" : "ies", retryInterval);
        executor.schedule(() -> runAndReschedule(executor, retryInterval), retryInterval.toMillis(),
                TimeUnit.MILLISECONDS);
    }

    /**
     * Tries every pending entry once.
     *
     * @return true if no entry is pending any more
     */
    synchronized boolean runPendingOnce() {
        attempt++;
        var iterator = pending.iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            try {
                apply(entry);
                iterator.remove();
            } catch (Exception e) {
                LOG.error("Capability init entry {} failed (attempt {}): {}", entry.describe(), attempt, e.getMessage());
                LOG.debug("Failure of capability init entry {}", entry.describe(), e);
            }
        }
        if (pending.isEmpty()) {
            LOG.info("All capability init entries are created or updated");
            completion.complete(null);
            return true;
        }
        return false;
    }

    private void apply(CapabilityInitEntry entry) throws Exception {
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

    public List<CapabilityInitEntry> pending() {
        synchronized (this) {
            return List.copyOf(pending);
        }
    }

    /** Completes when all entries succeeded. */
    public CompletableFuture<Void> completion() {
        return completion;
    }
}
