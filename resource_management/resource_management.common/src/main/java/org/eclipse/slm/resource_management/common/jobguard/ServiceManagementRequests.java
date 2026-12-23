package org.eclipse.slm.resource_management.common.jobguard;

import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;

/**
 * Requests to the service management are made while a user waits or a job is about to start: without timeouts, a service
 * management that does not answer would block them instead of being reported as unavailable.
 */
final class ServiceManagementRequests {

    static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
    static final Duration READ_TIMEOUT = Duration.ofSeconds(20);

    private ServiceManagementRequests() {
    }

    static RestClient restClient(String serviceManagementUrl) {
        return restClient(serviceManagementUrl, READ_TIMEOUT);
    }

    static RestClient restClient(String serviceManagementUrl, Duration readTimeout) {
        var requestFactory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1).connectTimeout(CONNECT_TIMEOUT).build());
        requestFactory.setReadTimeout(readTimeout);
        return RestClient.builder().baseUrl(serviceManagementUrl).requestFactory(requestFactory).build();
    }
}
