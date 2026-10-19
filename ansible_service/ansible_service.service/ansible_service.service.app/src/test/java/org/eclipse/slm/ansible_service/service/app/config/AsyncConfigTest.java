package org.eclipse.slm.ansible_service.service.app.config;

import org.junit.jupiter.api.Test;
import org.springframework.core.task.TaskRejectedException;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AsyncConfigTest {

    private static AnsibleServiceProperties props(int parallelism, int maxQueued) {
        return new AnsibleServiceProperties(new AnsibleServiceProperties.Jobs(parallelism, 20, "ee:1", List.of(), 1.0,
                1024, 1000, 0, "/tmp/cache", 240, 4.0, 8192, maxQueued), null, null);
    }

    @Test
    void jobExecutorFailsFastWithoutJobsSection() {
        assertThatThrownBy(() -> new AsyncConfig().ansibleJobExecutor(new AnsibleServiceProperties(null, null, null)))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("ansible-service.jobs must be configured");
    }

    @Test
    void jobExecutorRejectsJobsBeyondQueueCapacity() throws Exception {
        var executor = new AsyncConfig().ansibleJobExecutor(props(1, 2));
        var release = new CountDownLatch(1);
        try {
            for (var i = 0; i < 3; i++) { // 1 running + 2 queued
                executor.execute(() -> await(release));
            }
            assertThatThrownBy(() -> executor.execute(() -> { })).isInstanceOf(TaskRejectedException.class);
        } finally {
            release.countDown();
            executor.shutdown();
        }
    }

    @Test
    void shutdownDoesNotInterruptRunningJobs() throws Exception {
        var executor = new AsyncConfig().ansibleJobExecutor(props(1, 1));
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var interrupted = new AtomicBoolean();
        var done = new CompletableFuture<Void>();
        executor.execute(() -> {
            started.countDown();
            try {
                release.await();
            } catch (InterruptedException e) {
                interrupted.set(true);
            }
            done.complete(null);
        });
        assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();

        var shutdown = CompletableFuture.runAsync(executor::shutdown);
        Thread.sleep(200);
        release.countDown();
        shutdown.get(10, TimeUnit.SECONDS);
        done.get(5, TimeUnit.SECONDS);

        assertThat(interrupted).isFalse();
    }

    private static AnsibleServiceProperties resolveProps(int maxConcurrentResolutions) {
        return new AnsibleServiceProperties(new AnsibleServiceProperties.Jobs(1, 20, "ee:1", List.of(), 1.0,
                1024, 1000, 0, "/tmp/cache", 240, 4.0, 8192, 100, maxConcurrentResolutions, 30), null, null);
    }

    @Test
    void resolveExecutorFailsFastWithoutJobsSection() {
        assertThatThrownBy(() -> new AsyncConfig().ansibleResolveExecutor(new AnsibleServiceProperties(null, null, null)))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("ansible-service.jobs must be configured");
    }

    @Test
    void resolveExecutorRunsAtMostMaxConcurrentResolutionsAndQueuesNothing() throws Exception {
        var executor = new AsyncConfig().ansibleResolveExecutor(resolveProps(2));
        var release = new CountDownLatch(1);
        var started = new CountDownLatch(2);
        try {
            for (var i = 0; i < 2; i++) {
                executor.submit(() -> { started.countDown(); await(release); });
            }
            assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
            assertThatThrownBy(() -> executor.submit(() -> { })).isInstanceOf(RejectedExecutionException.class);
            assertThatThrownBy(() -> executor.submit(() -> "x")).isInstanceOf(RejectedExecutionException.class);
            assertThat(executor.getCorePoolSize()).isEqualTo(2);
            assertThat(executor.getMaximumPoolSize()).isEqualTo(2);
            assertThat(executor.getQueue()).isEmpty();
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void resolveExecutorAcceptsNewWorkAsSoonAsAResolutionHasCompleted() throws Exception {
        var executor = new AsyncConfig().ansibleResolveExecutor(resolveProps(1));
        try {
            // no race with the worker thread returning to the pool: 1000 strictly sequential submissions
            for (var i = 0; i < 1000; i++) {
                assertThat(executor.submit(() -> "ok").get(5, TimeUnit.SECONDS)).isEqualTo("ok");
            }
            assertThatThrownBy(() -> executor.submit(() -> { throw new IllegalStateException("x"); }).get())
                    .isInstanceOf(ExecutionException.class);
            assertThat(executor.submit(() -> "after failure").get(5, TimeUnit.SECONDS)).isEqualTo("after failure");
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void cancelledResolutionFreesItsSlot() throws Exception {
        var executor = new AsyncConfig().ansibleResolveExecutor(resolveProps(1));
        var started = new CountDownLatch(1);
        var interrupted = new CountDownLatch(1);
        try {
            var hanging = executor.submit(() -> {
                started.countDown();
                try {
                    new CountDownLatch(1).await();
                } catch (InterruptedException e) {
                    interrupted.countDown();
                }
            });
            assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
            assertThatThrownBy(() -> executor.submit(() -> "x")).isInstanceOf(RejectedExecutionException.class);

            hanging.cancel(true);
            assertThat(interrupted.await(5, TimeUnit.SECONDS)).isTrue();

            assertThat(eventually(() -> executor.submit(() -> "free again"))).isEqualTo("free again");
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void resolveExecutorUsesNamedThreads() throws Exception {
        var executor = new AsyncConfig().ansibleResolveExecutor(resolveProps(1));
        try {
            assertThat(executor.submit(() -> Thread.currentThread().getName()).get(5, TimeUnit.SECONDS))
                    .startsWith("ansible-resolve-");
        } finally {
            executor.shutdownNow();
        }
    }

    /** The interrupted task releases its slot when it returns; retries the submission briefly until then. */
    private static String eventually(java.util.concurrent.Callable<java.util.concurrent.Future<String>> submit)
            throws Exception {
        var deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (true) {
            try {
                return submit.call().get(5, TimeUnit.SECONDS);
            } catch (RejectedExecutionException e) {
                if (System.nanoTime() > deadline) {
                    throw e;
                }
                Thread.sleep(10);
            }
        }
    }

    @Test
    void resumeExecutorUsesVirtualThreads() throws Exception {
        var executor = new AsyncConfig().ansibleResumeExecutor();
        var virtual = new CompletableFuture<Boolean>();

        executor.execute(() -> virtual.complete(Thread.currentThread().isVirtual()));

        assertThat(virtual.get(5, TimeUnit.SECONDS)).isTrue();
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
