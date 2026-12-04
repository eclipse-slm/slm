package org.eclipse.slm.ansible_service.service.app;

import org.eclipse.slm.ansible_service.service.app.config.AnsibleServiceProperties;
import org.eclipse.slm.ansible_service.service.app.config.LogRetentionProperties;
import org.eclipse.slm.ansible_service.service.app.jobs.JobLogRetention;
import org.eclipse.slm.ansible_service.service.app.jobs.JobRecovery;
import org.eclipse.slm.ansible_service.service.app.jobs.JobRunner;
import org.eclipse.slm.ansible_service.service.app.jobs.JobService;
import org.eclipse.slm.ansible_service.service.app.security.CallerVerifier;
import org.eclipse.slm.common.parent.service.config.WebSecurityConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.core.task.TaskExecutor;
import org.springframework.test.web.servlet.MockMvc;

import java.util.concurrent.ThreadPoolExecutor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Smoke test of the complete Spring context: catches wiring errors such as missing qualifiers, missing beans (e.g.
 * TransactionOperations) or properties that do not bind. See {@link AbstractApplicationIT} for the test doubles.
 */
class ApplicationContextIT extends AbstractApplicationIT {

    @Autowired ApplicationContext context;
    @Autowired MockMvc mockMvc;

    @Test
    void contextStartsWithAllJobBeans() {
        assertThat(context.getBean(JobRunner.class)).isNotNull();
        assertThat(context.getBean(JobService.class)).isNotNull();
        assertThat(context.getBean(JobRecovery.class)).isNotNull();
        assertThat(context.getBean(CallerVerifier.class)).isNotNull();
        assertThat(context.getBean(WebSecurityConfig.class)).isNotNull();
        assertThat(context.getBean("ansibleJobExecutor", TaskExecutor.class)).isNotNull();
        assertThat(context.getBean("ansibleResumeExecutor", TaskExecutor.class)).isNotNull();
        assertThat(context.getBean("ansibleResolveExecutor", ThreadPoolExecutor.class).getMaximumPoolSize())
                .isEqualTo(16);
    }

    @Test
    void applicationYmlBindsSecurityAndJobLimits() {
        var properties = context.getBean(AnsibleServiceProperties.class);
        assertThat(properties.jobs().parallelism()).isEqualTo(2);
        assertThat(properties.jobs().maxQueued()).isEqualTo(100);
        assertThat(properties.jobs().maxConcurrentResolutions()).isEqualTo(16);
        assertThat(properties.jobs().resolveTimeoutSeconds()).isEqualTo(30);
        assertThat(properties.jobs().allowedImagePrefixes())
                .containsExactly("ghcr.io/eclipse-slm/");
        assertThat(properties.security().allowedCallers()).hasSize(2);
        // no system jobs by default: no client may run jobs with Vault admin access
        assertThat(properties.security().systemCallers()).isEmpty();
    }

    @Test
    void applicationYmlBindsLogRetention() {
        assertThat(context.getBean(JobLogRetention.class)).isNotNull();
        var retention = context.getBean(LogRetentionProperties.class);
        assertThat(retention.maxAgeDuration()).isEqualTo(java.time.Duration.ofDays(90));
        assertThat(retention.cleanupCron()).isEqualTo("0 45 3 * * *");
        assertThat(retention.enabled()).isTrue();
    }

    @Test
    void jobsWithoutTokenIsUnauthorized() throws Exception {
        mockMvc.perform(get("/jobs")).andExpect(status().isUnauthorized());
    }

    @Test
    void jobsWithUntrustedTokenIsUnauthorized() throws Exception {
        mockMvc.perform(get("/jobs").header("Authorization", "Bearer not-a-jwt"))
                .andExpect(status().isUnauthorized());
    }
}
