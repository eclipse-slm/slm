package org.eclipse.slm.resource_management.common.jobguard;

import org.eclipse.slm.common.keycloak.client.KeycloakServiceClient;

import javax.net.ssl.SSLException;

/** Authorization header with the resource management's own service account, for requests to other services. */
final class ServiceAccountToken {

    private ServiceAccountToken() {
    }

    static String authorizationOf(KeycloakServiceClient keycloakServiceClient) {
        try {
            return "Bearer " + keycloakServiceClient.getJwtAuthentication().getToken().getTokenValue();
        } catch (SSLException e) {
            throw new IllegalStateException("Failed to initialise TLS for the service account token request");
        }
    }
}
