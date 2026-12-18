package org.eclipse.slm.platform_management.features.user_management.impl;

import org.eclipse.slm.common.keycloak.client.KeycloakServiceClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Asks the resource management and the service management ({@code GET <service>/owner-groups/usage?group=...}) with
 * the service account token of the platform management. Its service account is in /backendServices, which those
 * endpoints accept besides admins.
 */
@Component
public class RestOwnerGroupUsageClient implements OwnerGroupUsageClient {

    private static final ParameterizedTypeReference<Map<String, Long>> USAGE_TYPE = new ParameterizedTypeReference<>() {};

    private final KeycloakServiceClient keycloakServiceClient;
    private final Map<String, String> serviceUrls = new LinkedHashMap<>();
    private final RestClient restClient;

    public RestOwnerGroupUsageClient(
            KeycloakServiceClient keycloakServiceClient,
            @Value("${resource-management.url:http://${resource-management.host:localhost}:${resource-management.port:9010}/resource-management}") String resourceManagementUrl,
            @Value("${service-management.url:http://${service-management.host:localhost}:${service-management.port:9020}/service-management}") String serviceManagementUrl) {
        this.keycloakServiceClient = keycloakServiceClient;
        this.serviceUrls.put("resource-management", resourceManagementUrl);
        this.serviceUrls.put("service-management", serviceManagementUrl);
        var requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofSeconds(5));
        requestFactory.setReadTimeout(Duration.ofSeconds(30));
        this.restClient = RestClient.builder().requestFactory(requestFactory).build();
    }

    @Override
    public Map<String, Map<String, Long>> getUsage(String fullPathGroupId) {
        String token;
        try {
            token = this.keycloakServiceClient.getJwtAuthentication().getToken().getTokenValue();
        } catch (Exception e) {
            throw new IllegalStateException("No service account token to ask the services for the objects of the group", e);
        }
        var usage = new LinkedHashMap<String, Map<String, Long>>();
        for (var service : this.serviceUrls.entrySet()) {
            Map<String, Long> serviceUsage;
            try {
                serviceUsage = this.restClient.get()
                        .uri(service.getValue() + "/owner-groups/usage?group={group}", fullPathGroupId)
                        .header("Authorization", "Bearer " + token)
                        .retrieve()
                        .body(USAGE_TYPE);
            } catch (Exception e) {
                // e.g. 403 if the token of the platform management lacks the audience of the service
                throw new IllegalStateException("Cannot ask " + service.getKey() + " for the objects of the group ("
                        + e.getMessage() + ")", e);
            }
            if (serviceUsage != null && serviceUsage.values().stream().anyMatch(count -> count != null && count > 0)) {
                usage.put(service.getKey(), serviceUsage);
            }
        }
        return usage;
    }
}
