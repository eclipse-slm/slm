package org.eclipse.slm.ansible_service.service.app.config;

import org.springframework.scheduling.concurrent.CustomizableThreadFactory;

import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.RunnableFuture;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Fixed pool of {@code size} threads that runs at most {@code size} tasks and never queues more: a task submitted
 * while all slots are taken is rejected with a {@link RejectedExecutionException}.
 *
 * <p>A slot is taken on submission and released as soon as the task's own code has returned (before its future
 * completes), so a caller that waited for the result can submit again right away. A plain
 * {@code SynchronousQueue}-based pool would reject in the short window in which the worker has finished the task but
 * not yet returned to the queue. A task cancelled before it started releases its slot when the worker skips it.
 */
final class BoundedResolveExecutor extends ThreadPoolExecutor {

    private static final long KEEP_ALIVE_SECONDS = 60;

    private final Semaphore slots;

    BoundedResolveExecutor(int size, String threadNamePrefix) {
        // the queue never holds more than "size" tasks: at most "size" tasks hold a slot
        super(size, size, KEEP_ALIVE_SECONDS, TimeUnit.SECONDS, new LinkedBlockingQueue<>(size),
                new CustomizableThreadFactory(threadNamePrefix), new AbortPolicy());
        this.slots = new Semaphore(size);
        allowCoreThreadTimeOut(true);
    }

    @Override
    public void execute(Runnable command) {
        if (!this.slots.tryAcquire()) {
            throw new RejectedExecutionException("All " + getMaximumPoolSize() + " slots are busy");
        }
        try {
            super.execute(command);
        } catch (RuntimeException | Error e) {
            release(command);
            throw e;
        }
    }

    @Override
    protected void afterExecute(Runnable r, Throwable t) {
        super.afterExecute(r, t);
        release(r);
    }

    @Override
    protected <T> RunnableFuture<T> newTaskFor(Callable<T> callable) {
        return new SlotTask<>(callable, new Slot());
    }

    @Override
    protected <T> RunnableFuture<T> newTaskFor(Runnable runnable, T value) {
        return newTaskFor(() -> {
            runnable.run();
            return value;
        });
    }

    private void release(Runnable task) {
        if (task instanceof SlotTask<?> slotTask) {
            slotTask.slot.release();
        } else {
            this.slots.release();
        }
    }

    /** Releases its slot at most once. */
    private final class Slot {
        private final AtomicBoolean released = new AtomicBoolean();

        void release() {
            if (this.released.compareAndSet(false, true)) {
                BoundedResolveExecutor.this.slots.release();
            }
        }
    }

    private static final class SlotTask<T> extends FutureTask<T> {
        private final Slot slot;

        SlotTask(Callable<T> callable, Slot slot) {
            super(() -> {
                try {
                    return callable.call();
                } finally {
                    slot.release();
                }
            });
            this.slot = slot;
        }
    }
}
