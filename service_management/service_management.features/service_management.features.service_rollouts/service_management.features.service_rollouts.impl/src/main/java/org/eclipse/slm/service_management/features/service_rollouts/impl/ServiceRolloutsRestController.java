package org.eclipse.slm.service_management.features.service_rollouts.impl;

import io.swagger.v3.oas.annotations.tags.Tag;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRollout;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutNotFoundException;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutPage;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutRequest;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutsRestApi;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutsRestApiConfig;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping(ServiceRolloutsRestApiConfig.BASE_PATH)
@Tag(name = ServiceRolloutsRestApiConfig.TAG)
public class ServiceRolloutsRestController implements ServiceRolloutsRestApi {

    private final ServiceRolloutHandler serviceRolloutHandler;

    public ServiceRolloutsRestController(ServiceRolloutHandler serviceRolloutHandler) {
        this.serviceRolloutHandler = serviceRolloutHandler;
    }

    @Override
    public ResponseEntity<ServiceRollout> previewServiceRollout(ServiceRolloutRequest request) {
        return ResponseEntity.ok(this.serviceRolloutHandler.preview(request, jwt()));
    }

    @Override
    public ResponseEntity<ServiceRollout> createServiceRollout(ServiceRolloutRequest request) {
        return ResponseEntity.ok(this.serviceRolloutHandler.create(request, jwt()));
    }

    @Override
    public ResponseEntity<ServiceRolloutPage> getServiceRollouts(UUID serviceOfferingId, int page, int size) {
        return ResponseEntity.ok(this.serviceRolloutHandler.list(serviceOfferingId, page, size, jwt()));
    }

    @Override
    public ResponseEntity<ServiceRollout> getServiceRollout(UUID serviceRolloutId) throws ServiceRolloutNotFoundException {
        return ResponseEntity.ok(this.serviceRolloutHandler.get(serviceRolloutId, jwt()));
    }

    @Override
    public ResponseEntity<ServiceRollout> pauseServiceRollout(UUID serviceRolloutId) throws ServiceRolloutNotFoundException {
        return ResponseEntity.ok(this.serviceRolloutHandler.pause(serviceRolloutId, jwt()));
    }

    @Override
    public ResponseEntity<ServiceRollout> resumeServiceRollout(UUID serviceRolloutId) throws ServiceRolloutNotFoundException {
        return ResponseEntity.ok(this.serviceRolloutHandler.resume(serviceRolloutId, jwt()));
    }

    @Override
    public ResponseEntity<ServiceRollout> cancelServiceRollout(UUID serviceRolloutId) throws ServiceRolloutNotFoundException {
        return ResponseEntity.ok(this.serviceRolloutHandler.cancel(serviceRolloutId, jwt()));
    }

    private static JwtAuthenticationToken jwt() {
        return (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
    }
}
