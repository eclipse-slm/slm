package org.eclipse.slm.ansible_service.service.app.config;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JobBeansTest {

    @Test
    void jobRunnerFailsFastWithoutJobsSection() {
        var properties = new AnsibleServiceProperties(null, null, null);

        assertThatThrownBy(() -> new JobBeans().jobRunner(null, null, null, null, null, null, properties, null, null,
                null))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("ansible-service.jobs must be configured");
    }
}
