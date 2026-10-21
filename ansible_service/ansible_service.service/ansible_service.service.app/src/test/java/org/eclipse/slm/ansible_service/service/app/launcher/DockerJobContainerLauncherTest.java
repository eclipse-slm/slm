package org.eclipse.slm.ansible_service.service.app.launcher;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

class DockerJobContainerLauncherTest {

    static final String DIGEST = "sha256:0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    @ParameterizedTest
    @CsvSource({
            "ee, false",
            "ghcr.io/eclipse-slm/ansible-ee-base, false",
            "ghcr.io/eclipse-slm/ansible-ee-base:1.5.0, true",
            "host:5000/img, false",
            "host:5000/img:1, true",
            "img@" + DIGEST + ", true",
            "host:5000/img@" + DIGEST + ", true",
    })
    void detectsTagOrDigest(String image, boolean expected) {
        assertThat(DockerJobContainerLauncher.hasTagOrDigest(image)).isEqualTo(expected);
    }
}
