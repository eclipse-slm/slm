package org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances;

import org.eclipse.slm.common.access.AccessMode;
import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ServiceInstanceReadAccess;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
public class ServiceInstanceReadAccessImpl implements ServiceInstanceReadAccess {

    private final ServiceInstancePersistence serviceInstancePersistence;

    public ServiceInstanceReadAccessImpl(ServiceInstancePersistence serviceInstancePersistence) {
        this.serviceInstancePersistence = serviceInstancePersistence;
    }

    @Override
    public boolean mayRead(UUID serviceInstanceId, Authentication caller) {
        return serviceInstanceId != null && caller instanceof JwtAuthenticationToken jwt
                && this.serviceInstancePersistence.getById(serviceInstanceId, UserContext.fromJwt(jwt), AccessMode.READ)
                        .isPresent();
    }
}
