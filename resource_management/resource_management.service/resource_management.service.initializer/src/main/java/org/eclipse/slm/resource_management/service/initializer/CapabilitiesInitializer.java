package org.eclipse.slm.resource_management.service.initializer;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import org.eclipse.slm.resource_management.service.client.ResourceManagementClientFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

/**
 * Creates or updates the capabilities listed in {@code capabilities.json} of the init directory. The file contains
 * references to capability repositories ({@code {"repositoryUrl": ..., "ref": ...}}) and, for development, inline
 * capability definitions (see {@link CapabilityInitFile}). Failed entries are retried every
 * {@code slm.capabilities.init.retry-interval} (default 10 minutes) in the background until all succeeded, then the
 * application exits. Repository URLs can be rewritten for git mirrors with
 * {@code slm.capabilities.init.repository-url-rewrites} ({@code <prefix>=<replacement>}, comma separated).
 */
@Component
public class CapabilitiesInitializer extends AbstractInitializer {
    private static final Logger LOG = LoggerFactory.getLogger(CapabilitiesInitializer.class);
    private static final String FILENAME = "capabilities";
    private static final String FILE_EXTENSION= ".json";

    /** Replaces {@code ${slm.version}} in inline entries; defaults to the version of this application. */
    @Value("${ansible-ee.version:${application.version:latest}}")
    private String slmVersion;

    @Value("${slm.capabilities.init.retry-interval:10m}")
    private Duration retryInterval;

    @Value("${slm.capabilities.init.repository-url-rewrites:}")
    private List<String> repositoryUrlRewrites;

    private ScheduledExecutorService executor;

    public CapabilitiesInitializer(
            FileUtil fileUtil,
            ResourceManagementClientFactory resourceManagementClientFactory
    ) {
        super(fileUtil, resourceManagementClientFactory);
    }

    /**
     * Runs once the application context is completely refreshed, not in {@code @PostConstruct}: the init thread calls
     * the Feign clients, whose child contexts create shared singletons (e.g. the Jackson customizers) of this context.
     * Started during the refresh, it races with the main thread creating the same singletons; the refresh then fails
     * ("Could not register object ... under bean name ...") and the application exits with an error.
     */
    @EventListener(ApplicationReadyEvent.class)
    public void init() throws FileNotFoundException {
        var files = this.fileUtil.findFiles(
                this.getInitDirectory(),
                FILENAME,
                FILE_EXTENSION
        );

        if (files.length == 0) {
            LOG.info("No init file '" + this.getInitDirectory() + FILENAME + FILE_EXTENSION + "' found " +
                    "--> Skipping initialization of capabilities");
            return;
        }
        var capabilitiesInitFile = files[0];

        List<CapabilityInitEntry> entries;
        try {
            entries = CapabilityInitFile.parse(
                    Files.readString(capabilitiesInitFile.toPath(), StandardCharsets.UTF_8),
                    Map.of(InitPlaceholders.SLM_VERSION, this.slmVersion),
                    new ObjectMapper());
        } catch (IOException | JacksonException e) {
            LOG.error("Failed to load capabilities from file '{}'. Skipping initialization of capabilities.",
                    capabilitiesInitFile.getAbsolutePath(), e);
            return;
        }
        if (entries.isEmpty()) {
            return;
        }

        var runner = new CapabilityInitRunner(this.resourceManagementClient.capabilities(),
                new RepositoryUrlRewriter(this.repositoryUrlRewrites), entries);
        // Non-daemon thread: keeps the application alive while entries are pending, the startup itself is not blocked
        this.executor = Executors.newSingleThreadScheduledExecutor(r -> {
            var thread = new Thread(r, "capabilities-init");
            thread.setDaemon(false);
            return thread;
        });
        runner.completion().whenComplete((ignored, error) -> this.executor.shutdown());
        LOG.info("Initializing {} capabilities (retry interval {})", entries.size(), this.retryInterval);
        runner.start(this.executor, this.retryInterval);
    }

    @PreDestroy
    public void stop() {
        if (this.executor != null) {
            this.executor.shutdownNow();
        }
    }
}
