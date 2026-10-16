package org.eclipse.slm.ansible_service.service.app.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

@Configuration
@EnableConfigurationProperties(AnsibleServiceProperties.class)
public class AsyncConfig {

    @Bean(name = "ansibleJobExecutor")
    public ThreadPoolTaskExecutor ansibleJobExecutor(AnsibleServiceProperties properties) {
        var executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(properties.jobs().parallelism());
        executor.setMaxPoolSize(properties.jobs().parallelism());
        executor.setQueueCapacity(Integer.MAX_VALUE);
        executor.setThreadNamePrefix("ansible-job-");
        executor.initialize();
        return executor;
    }
}
