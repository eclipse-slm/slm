package org.eclipse.slm.common.minio.client.test;

import org.eclipse.slm.common.minio.client.MinioClient;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class PresignedUrlTest {

    @Test
    void presignedUrlUsesThePublicEndpointIfConfigured() {
        var client = new MinioClient("http", "minio", 9000, "key", "secret", "https", "slm.example.org", 9443);
        client.init();

        var url = client.getPresignedGetUrl("slm", "a/b.zip", Duration.ofMinutes(5));

        assertThat(url).startsWith("https://slm.example.org:9443/slm/a/b.zip?").contains("X-Amz-Signature=");
    }

    @Test
    void presignedUrlUsesTheInternalEndpointWithoutPublicEndpoint() {
        var client = new MinioClient("http", "minio", 9000, "key", "secret");
        client.init();

        var url = client.getPresignedGetUrl("slm", "a/b.zip", Duration.ofMinutes(5));

        assertThat(url).startsWith("http://minio:9000/slm/a/b.zip?");
    }
}
