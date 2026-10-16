package org.eclipse.slm.ansible_service.service.app.config;

import org.junit.jupiter.api.Test;
import org.springframework.core.task.TaskRejectedException;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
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
