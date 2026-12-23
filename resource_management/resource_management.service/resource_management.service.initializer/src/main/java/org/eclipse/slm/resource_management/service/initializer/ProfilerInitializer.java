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
 * Creates or updates the profilers listed in {@code profiler.json} of the init directory, like
 * {@link CapabilitiesInitializer}: the file contains references to profiler repositories
 * ({@code {"repositoryUrl": ..., "ref": ...}}, imported via {@code POST /resources/profiler/import-from-git}) and, for
 * development, inline profiler definitions (see {@link ProfilerInitFile}). Failed entries (e.g. a tag that does not
 * exist yet) are retried every {@code slm.profilers.init.retry-interval} (default: the capability retry interval, 10
 * minutes) in the background until all succeeded. Repository URLs are rewritten with the same rules as the
 * capability references ({@code slm.capabilities.init.repository-url-rewrites}).
 */
@Component
public class ProfilerInitializer extends AbstractInitializer {
    private static final Logger LOG = LoggerFactory.getLogger(ProfilerInitializer.class);
    private static final String FILENAME = "profiler";
    private static final String FILE_EXTENSION = ".json";

    /** Replaces {@code ${slm.version}} in inline entries; defaults to the version of this application. */
    @Value("${ansible-ee.version:${application.version:latest}}")
    private String slmVersion;

    @Value("${slm.profilers.init.retry-interval:${slm.capabilities.init.retry-interval:10m}}")
    private Duration retryInterval;

    @Value("${slm.capabilities.init.repository-url-rewrites:}")
    private List<String> repositoryUrlRewrites;

    private ScheduledExecutorService executor;

    public ProfilerInitializer(FileUtil fileUtil, ResourceManagementClientFactory resourceManagementClientFactory) {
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
                    "--> Skipping initialization of profiler");
            return;
        }
        var profilerInitFile = files[0];

        List<ProfilerInitEntry> entries;
        try {
            entries = ProfilerInitFile.parse(
                    Files.readString(profilerInitFile.toPath(), StandardCharsets.UTF_8),
                    Map.of(InitPlaceholders.SLM_VERSION, this.slmVersion),
                    new ObjectMapper());
        } catch (IOException | JacksonException e) {
            LOG.error("Failed to load profilers from file '{}'. Skipping initialization of profilers.",
                    profilerInitFile.getAbsolutePath(), e);
            return;
        }
        if (entries.isEmpty()) {
            return;
        }

        var runner = new ProfilerInitRunner(this.resourceManagementClient.profiler(),
                new RepositoryUrlRewriter(this.repositoryUrlRewrites), entries);
        // Non-daemon thread: keeps the application alive while entries are pending, the startup itself is not blocked
        this.executor = Executors.newSingleThreadScheduledExecutor(r -> {
            var thread = new Thread(r, "profiler-init");
            thread.setDaemon(false);
            return thread;
        });
        runner.completion().whenComplete((ignored, error) -> this.executor.shutdown());
        LOG.info("Initializing {} profilers (retry interval {})", entries.size(), this.retryInterval);
        runner.start(this.executor, this.retryInterval);
    }

    @PreDestroy
    public void stop() {
        if (this.executor != null) {
            this.executor.shutdownNow();
        }
    }
}
