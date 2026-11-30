package org.eclipse.slm.ansible_service.service.app.launcher;

import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.command.InspectImageCmd;
import com.github.dockerjava.api.command.InspectImageResponse;
import com.github.dockerjava.api.exception.DockerClientException;
import com.github.dockerjava.api.exception.NotFoundException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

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

    private final DockerClient docker = mock(DockerClient.class);
    private final InspectImageCmd inspect = mock(InspectImageCmd.class);
    private final DockerJobContainerLauncher launcher = new DockerJobContainerLauncher(docker, new RunnerEventParser());

    /**
     * The socket proxy closes idle keep-alive connections after 10 s; the first request on such a pooled connection
     * fails with an I/O error and must not fail the job.
     */
    @Test
    void ensureImageRetriesTransportErrorsOfInspect() {
        when(docker.inspectImageCmd(anyString())).thenReturn(inspect);
        when(inspect.exec())
                .thenThrow(new DockerClientException("Could not read response (NoHttpResponseException)"))
                .thenThrow(new DockerClientException("Could not read response (NoHttpResponseException)"))
                .thenReturn(mock(InspectImageResponse.class));

        launcher.ensureImage("ghcr.io/eclipse-slm/ansible-ee-base:1");

        verify(inspect, times(3)).exec();
        verify(docker, never()).pullImageCmd(anyString());
    }

    @Test
    void ensureImageGivesUpAfterRepeatedTransportErrors() {
        when(docker.inspectImageCmd(anyString())).thenReturn(inspect);
        when(inspect.exec()).thenThrow(new DockerClientException("down"));

        assertThatThrownBy(() -> launcher.ensureImage("ghcr.io/eclipse-slm/ansible-ee-base:1"))
                .isInstanceOf(DockerClientException.class);
        verify(inspect, times(DockerJobContainerLauncher.INSPECT_ATTEMPTS)).exec();
    }

    @Test
    void ensureImageDoesNotRetryAMissingImage() {
        when(docker.inspectImageCmd(anyString())).thenReturn(inspect);
        when(inspect.exec()).thenThrow(new NotFoundException("no such image"));
        // pulling is not stubbed: the mock returns null, so the launcher fails after the single inspect
        assertThatThrownBy(() -> launcher.ensureImage("ghcr.io/eclipse-slm/ansible-ee-base:1"))
                .isInstanceOf(RuntimeException.class);
        verify(inspect, times(1)).exec();
    }
}
