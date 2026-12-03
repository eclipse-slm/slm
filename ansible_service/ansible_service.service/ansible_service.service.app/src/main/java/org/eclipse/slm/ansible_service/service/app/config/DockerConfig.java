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
                .withDockerHost(properties.requireDocker().host())
                .build();
        // Zerodep transport (shaded httpclient5): the plain httpclient5 transport of docker-java 3.4.0 does not work
        // with the httpclient5 version managed by the root pom (unix:// hosts are connected via TCP localhost:2375).
        // No response timeout: waiting for a container and following its logs are long-lived requests that may stay
        // silent for longer than any fixed timeout; job timeouts are enforced by the launcher.
        var httpClient = new ZerodepDockerHttpClient.Builder()
                .dockerHost(config.getDockerHost())
                .sslConfig(config.getSSLConfig())
                .maxConnections(maxConnections(properties))
                .connectionTimeout(Duration.ofSeconds(30))
                .build();
        // the Docker socket proxy closes idle connections that the pool still holds (see the class)
        return DockerClientImpl.getInstance(config,
                new StaleConnectionRetryingHttpClient(httpClient, maxConnections(properties) + 1));
    }

    /**
     * Each running job holds two long-lived connections (waiting for the container and following its logs) plus
     * short requests (inspect, stop, remove); at least 20 connections remain for image pulls and other requests.
     */
    static int maxConnections(AnsibleServiceProperties properties) {
        var parallelism = properties.jobs() == null ? 0 : properties.jobs().parallelism();
        return Math.max(20, parallelism * 3);
    }
}
