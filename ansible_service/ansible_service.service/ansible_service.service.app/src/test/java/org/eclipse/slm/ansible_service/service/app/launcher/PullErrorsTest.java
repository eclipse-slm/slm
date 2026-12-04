package org.eclipse.slm.ansible_service.service.app.launcher;

import com.github.dockerjava.api.exception.DockerClientException;
import com.github.dockerjava.api.exception.DockerException;
import com.github.dockerjava.api.exception.InternalServerErrorException;
import com.github.dockerjava.api.exception.NotFoundException;
import com.github.dockerjava.api.exception.UnauthorizedException;
import org.junit.jupiter.api.Test;

import java.net.UnknownHostException;

import static org.assertj.core.api.Assertions.assertThat;

class PullErrorsTest {

    @Test
    void notFound() {
        assertThat(PullErrors.describe(new NotFoundException("pull access denied?? x"))).isEqualTo("Image not found in registry");
        assertThat(PullErrors.describe(new InternalServerErrorException("manifest unknown: manifest unknown")))
                .isEqualTo("Image not found in registry");
    }

    @Test
    void denied() {
        var expected = "Registry denied access (authentication required)";
        assertThat(PullErrors.describe(new UnauthorizedException("x"))).isEqualTo(expected);
        assertThat(PullErrors.describe(new DockerException("forbidden", 403))).isEqualTo(expected);
        assertThat(PullErrors.describe(new DockerClientException("Could not pull image: denied: denied")))
                .isEqualTo(expected);
        assertThat(PullErrors.describe(new InternalServerErrorException(
                "Head \"https://ghcr.io/v2/x/manifests/latest\": denied"))).isEqualTo(expected);
    }

    @Test
    void unreachableAndTimeout() {
        assertThat(PullErrors.describe(new RuntimeException(new UnknownHostException("ghcr.io"))))
                .isEqualTo("Registry unreachable");
        assertThat(PullErrors.describe(new InternalServerErrorException("dial tcp: lookup ghcr.io: no such host")))
                .isEqualTo("Registry unreachable");
        assertThat(PullErrors.describe(new IllegalStateException("Timed out pulling img"))).isEqualTo("Timed out");
    }

    @Test
    void unknownFallsBackToTypeNameWithoutMessage() {
        var e = new DockerException("secret-token-123 something", 500);
        assertThat(PullErrors.describe(e)).isEqualTo("Pull failed (DockerException)");
        assertThat(PullErrors.reason(e)).isNull();
    }
}
