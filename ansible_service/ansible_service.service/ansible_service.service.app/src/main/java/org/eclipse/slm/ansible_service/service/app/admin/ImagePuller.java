package org.eclipse.slm.ansible_service.service.app.admin;

import org.eclipse.slm.ansible_service.service.app.launcher.JobContainerLauncher;
import org.eclipse.slm.ansible_service.service.app.launcher.PullErrors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.task.TaskExecutor;

import java.util.Map;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Pulls images in the background and remembers which pulls are running and why the last pull of an image failed
 * (kept in memory, lost on restart).
 */
public class ImagePuller {

    private static final Logger LOG = LoggerFactory.getLogger(ImagePuller.class);

    static final int MAX_ERROR_LENGTH = 200;

    private final JobContainerLauncher launcher;
    private final TaskExecutor executor;
    private final Set<String> pulling = ConcurrentHashMap.newKeySet();
    private final Set<String> started = ConcurrentHashMap.newKeySet();
    private final Map<String, String> lastErrors = new ConcurrentHashMap<>();

    public ImagePuller(JobContainerLauncher launcher, TaskExecutor executor) {
        this.launcher = launcher;
        this.executor = executor;
    }

    /**
     * Starts pulling the image in the background.
     *
     * @return {@code false} if the image is already being pulled
     * @throws org.springframework.core.task.TaskRejectedException if the executor does not accept the task
     */
    public boolean start(String image) {
        if (!this.pulling.add(image)) {
            return false;
        }
        this.started.add(image);
        try {
            this.executor.execute(() -> run(image));
        } catch (RuntimeException e) {
            this.pulling.remove(image);
            throw e;
        }
        return true;
    }

    private void run(String image) {
        try {
            this.launcher.pullImage(image);
            this.lastErrors.remove(image);
        } catch (RuntimeException e) {
            var description = describe(e);
            LOG.warn("Pulling image '{}' failed: {}", image, description);
            LOG.debug("Pulling image '{}' failed with {}", image, e.getClass().getName());
            this.lastErrors.put(image, description);
        } finally {
            this.pulling.remove(image);
        }
    }

    /** Short message without details of the failure (they can contain registry responses). */
    static String describe(RuntimeException e) {
        var message = PullErrors.describe(e);
        return message.length() > MAX_ERROR_LENGTH ? message.substring(0, MAX_ERROR_LENGTH) : message;
    }

    /** @return all images a pull was started for since the start of the service (running, failed or finished), sorted */
    public SortedSet<String> pulledImages() {
        return new TreeSet<>(this.started);
    }

    public boolean isPulling(String image) {
        return this.pulling.contains(image);
    }

    /** @return the short error of the last failed pull of the image, or {@code null} */
    public String lastError(String image) {
        return this.lastErrors.get(image);
    }
}
