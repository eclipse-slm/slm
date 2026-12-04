package org.eclipse.slm.resource_management.service.initializer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Applies the entries of an init file in Resource Management and retries the failed ones every
 * {@code retryInterval} until all succeeded. Entries that fail (Resource Management or a repository not reachable,
 * file or tag missing, validation) are logged and retried; they never stop the other entries.
 *
 * @param <E> type of the entries
 */
public abstract class RetryingInitRunner<E> {

    private static final Logger LOG = LoggerFactory.getLogger(RetryingInitRunner.class);

    private final String kind;
    private final List<E> pending;
    private final CompletableFuture<Void> completion = new CompletableFuture<>();
    private int attempt = 0;

    /**
     * @param kind name of the entries in log messages, e.g. {@code capability}
     */
    protected RetryingInitRunner(String kind, List<E> entries) {
        this.kind = kind;
        this.pending = new ArrayList<>(entries);
    }

    /** Creates or updates the entity of {@code entry}; throws if it failed. */
    protected abstract void apply(E entry) throws Exception;

    /** Human-readable description of {@code entry} for log messages. */
    protected abstract String describe(E entry);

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
        LOG.warn("{} {} init entr{} failed; retrying in {}", pending.size(), kind,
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
                LOG.error("{} init entry {} failed (attempt {}): {}", capitalize(kind), describe(entry), attempt,
                        e.getMessage());
                LOG.debug("Failure of {} init entry {}", kind, describe(entry), e);
            }
        }
        if (pending.isEmpty()) {
            LOG.info("All {} init entries are created or updated", kind);
            completion.complete(null);
            return true;
        }
        return false;
    }

    public List<E> pending() {
        synchronized (this) {
            return List.copyOf(pending);
        }
    }

    /** Completes when all entries succeeded. */
    public CompletableFuture<Void> completion() {
        return completion;
    }

    private static String capitalize(String value) {
        return value.isEmpty() ? value : Character.toUpperCase(value.charAt(0)) + value.substring(1);
    }
}
