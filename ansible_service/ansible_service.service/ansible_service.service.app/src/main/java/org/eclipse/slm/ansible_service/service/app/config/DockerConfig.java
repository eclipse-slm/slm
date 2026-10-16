package org.eclipse.slm.ansible_service.service.app.config;

import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.core.DefaultDockerClientConfig;
import com.github.dockerjava.core.DockerClientImpl;
import com.github.dockerjava.zerodep.ZerodepDockerHttpClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

@Configuration
public class DockerConfig {

    @Bean
    public DockerClient dockerClient(AnsibleServiceProperties properties) {
        var config = DefaultDockerClientConfig.createDefaultConfigBuilder()
                .withDockerHost(properties.docker().host())
                .build();
        // Zerodep transport (shaded httpclient5): the plain httpclient5 transport of docker-java 3.4.0 does not work
        // with the httpclient5 version managed by the root pom (unix:// hosts are connected via TCP localhost:2375).
        // No response timeout: waiting for a container and following its logs are long-lived requests that may stay
        // silent for longer than any fixed timeout; job timeouts are enforced by the launcher.
        var httpClient = new ZerodepDockerHttpClient.Builder()
                .dockerHost(config.getDockerHost())
                .sslConfig(config.getSSLConfig())
                .maxConnections(50)
                .connectionTimeout(Duration.ofSeconds(30))
                .build();
        return DockerClientImpl.getInstance(config, httpClient);
    }
}
