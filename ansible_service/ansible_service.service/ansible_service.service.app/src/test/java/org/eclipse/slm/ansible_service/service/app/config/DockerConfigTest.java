package org.eclipse.slm.ansible_service.service.app.config;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DockerConfigTest {

    @Test
    void dockerClientFailsFastWithoutDockerSection() {
        assertThatThrownBy(() -> new DockerConfig().dockerClient(new AnsibleServiceProperties(null, null, null)))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("ansible-service.docker must be configured");
    }
}
