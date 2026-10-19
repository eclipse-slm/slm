package org.eclipse.slm.ansible_service.service.app.config;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JobBeansTest {

    @Test
    void jobRunnerFailsFastWithoutJobsSection() {
        var properties = new AnsibleServiceProperties(null, null, null);

        assertThatThrownBy(() -> new JobBeans().jobRunner(null, null, null, null, null, null, properties, null, null))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("ansible-service.jobs must be configured");
    }

    @Test
    void jobServiceFailsFastWithoutSecuritySection() {
        var properties = new AnsibleServiceProperties(
                new AnsibleServiceProperties.Jobs(2, 20, "default-ee:1", List.of("default-ee"), 1.0, 1024, 1000, 0,
                        "/tmp/cache"),
                null, null);

        assertThatThrownBy(() -> new JobBeans().jobService(null, null, null, null, null, properties, null, null, null, null))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("ansible-service.security must be configured");
    }
}
