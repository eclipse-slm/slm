package org.eclipse.slm.ansible_service.service.app.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.SimpleAsyncTaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

@Configuration
@EnableConfigurationProperties(AnsibleServiceProperties.class)
public class AsyncConfig {

    /** Seconds the shutdown waits for running jobs before it continues (jobs are never interrupted). */
    static final int AWAIT_TERMINATION_SECONDS = 5;

    /**
     * Executes new jobs: {@code jobs.parallelism} at a time, at most {@code jobs.max-queued} waiting; further jobs are
     * rejected with a {@link org.springframework.core.task.TaskRejectedException}.
     *
     * <p>Shutdown does not interrupt running jobs: their containers keep running and are re-attached by
     * {@link org.eclipse.slm.ansible_service.service.app.jobs.JobRecovery} after the restart. Queued jobs are not
     * started any more (see {@link org.eclipse.slm.ansible_service.service.app.jobs.JobRunner#onShutdown()}).
     */
    @Bean(name = "ansibleJobExecutor")
    public ThreadPoolTaskExecutor ansibleJobExecutor(AnsibleServiceProperties properties) {
        var jobs = properties.requireJobs();
        var executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(jobs.parallelism());
        executor.setMaxPoolSize(jobs.parallelism());
        executor.setQueueCapacity(jobs.maxQueued());
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(AWAIT_TERMINATION_SECONDS);
        executor.setThreadNamePrefix("ansible-job-");
        executor.initialize();
        return executor;
    }

    /**
     * Monitors jobs re-attached after a restart (they only wait for their container), so they never take slots of
     * {@code ansibleJobExecutor}. Virtual threads, unbounded; not interrupted on shutdown.
     */
    @Bean(name = "ansibleResumeExecutor")
    public SimpleAsyncTaskExecutor ansibleResumeExecutor() {
        var executor = new SimpleAsyncTaskExecutor("ansible-resume-");
        executor.setVirtualThreads(true);
        return executor;
    }
}
