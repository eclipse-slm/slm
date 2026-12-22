package org.eclipse.slm.service_management.features.service_deployment.impl.gates;

import org.eclipse.slm.common.restclient.feign.FeignResponseException;
import org.eclipse.slm.resource_management.common.production_windows.ProductionWindowState;
import org.eclipse.slm.resource_management.service.client.ResourceManagementClientFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/** Asks the resource management for the production windows, with the service account of the service management. */
@Component
public class ResourceManagementProductionWindows implements ProductionWindows {

    private static final int GONE = 410;

    private final ResourceManagementClientFactory resourceManagementClientFactory;
    private final Supplier<JwtAuthenticationToken> systemAuthentication;

    public ResourceManagementProductionWindows(ResourceManagementClientFactory resourceManagementClientFactory,
            @Qualifier("systemAuthenticationSupplier") Supplier<JwtAuthenticationToken> systemAuthentication) {
        this.resourceManagementClientFactory = resourceManagementClientFactory;
        this.systemAuthentication = systemAuthentication;
    }

    @Override
    public ProductionWindowState stateOf(UUID resourceId) {
        try {
            return this.request(resourceId, null);
        } catch (RuntimeException e) {
            throw unavailable(resourceId, e);
        }
    }

    @Override
    public Optional<ProductionWindowState> stateOf(UUID resourceId, UUID profileId) {
        try {
            return Optional.of(this.request(resourceId, profileId));
        } catch (FeignResponseException e) {
            // Only 410 means "profile deleted"; a 404 may as well come from a service that is just starting
            if (e.getStatusCode() == GONE) {
                return Optional.empty();
            }
            throw unavailable(resourceId, e);
        } catch (RuntimeException e) {
            throw unavailable(resourceId, e);
        }
    }

    private ProductionWindowState request(UUID resourceId, UUID profileId) {
        var token = this.systemAuthentication.get().getToken().getTokenValue();
        var state = this.resourceManagementClientFactory.createWithBearerTokenAuth(token).productionWindows()
                .getProductionWindowState(resourceId, profileId).getBody();
        if (state == null || (profileId != null && !state.hasWindow())) {
            throw new IllegalStateException("No state in the answer");
        }
        return state;
    }

    private static UnavailableException unavailable(UUID resourceId, RuntimeException cause) {
        // Class name only and no cause: messages of client exceptions contain the request with its token
        return new UnavailableException("Resource management did not tell the production window of resource '"
                + resourceId + "' (" + cause.getClass().getSimpleName() + ")");
    }
}
