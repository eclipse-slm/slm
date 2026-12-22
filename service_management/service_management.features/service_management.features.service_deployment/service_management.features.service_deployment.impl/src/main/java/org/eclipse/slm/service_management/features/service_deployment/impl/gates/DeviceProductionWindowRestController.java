package org.eclipse.slm.service_management.features.service_deployment.impl.gates;

import io.swagger.v3.oas.annotations.tags.Tag;
import org.eclipse.slm.service_management.features.change_requests.api.DeviceIdentity;
import org.eclipse.slm.service_management.features.service_deployment.api.devicewindow.DeviceProductionWindow;
import org.eclipse.slm.service_management.features.service_deployment.api.devicewindow.DeviceProductionWindowRestApi;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstanceNotFoundException;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstancesRestApiConfig;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancePersistence;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

@RestController
@RequestMapping(ServiceInstancesRestApiConfig.BASE_PATH)
@Tag(name = "Service Instance Production Window")
public class DeviceProductionWindowRestController implements DeviceProductionWindowRestApi {

    private static final Logger LOG = LoggerFactory.getLogger(DeviceProductionWindowRestController.class);

    private final ProductionWindows productionWindows;
    private final ServiceInstancePersistence serviceInstancePersistence;

    public DeviceProductionWindowRestController(ProductionWindows productionWindows,
                                                ServiceInstancePersistence serviceInstancePersistence) {
        this.productionWindows = productionWindows;
        this.serviceInstancePersistence = serviceInstancePersistence;
    }

    @Override
    public ResponseEntity<DeviceProductionWindow> getProductionWindow(UUID serviceInstanceId)
            throws ServiceInstanceNotFoundException {
        // The windows are read as the SLM itself, so the caller is checked here; before the existence of the instance,
        // so that a device learns nothing about others
        if (!DeviceIdentity.isBoundTo(SecurityContextHolder.getContext().getAuthentication(), serviceInstanceId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Only the client of the service instance itself may read its production window");
        }
        var serviceInstance = this.serviceInstancePersistence.getByIdUnfiltered(serviceInstanceId)
                .orElseThrow(() -> new ServiceInstanceNotFoundException(serviceInstanceId));
        try {
            var state = this.productionWindows.stateOf(serviceInstance.getResourceId());
            return ResponseEntity.ok(new DeviceProductionWindow(
                    state.hasWindow(), state.open(), state.openUntil(), state.nextWindowStart()));
        } catch (ProductionWindows.UnavailableException e) {
            LOG.warn("Production window for service instance [id='{}'] not known: {}", serviceInstanceId, e.getMessage());
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "The production window is not known at the moment");
        }
    }
}
