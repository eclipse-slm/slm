package org.eclipse.slm.service_management.features.service_deployment.api.devicewindow;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstanceNotFoundException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;

import java.util.UUID;

/**
 * Production window for a device that applies changes on its own, e.g. a local guard on an edge device. Mounted below
 * the service instances API.
 */
public interface DeviceProductionWindowRestApi {

    @RequestMapping(value = "/{serviceInstanceId}/production-window", method = RequestMethod.GET)
    @Operation(summary = "Get the production window of the resource a service instance runs on, for the device itself",
            description = "Tells a device whether it may change something now. Bound to the service instance: requires "
                    + "a token of the instance's own Keycloak client slm-service-<serviceInstanceId> (claim azp) with "
                    + "the realm role slm-device. A device must treat every other answer than 200 like a closed window.")
    @ApiResponse(responseCode = "200", description = "State of the window now; hasWindow is false and open is true if "
            + "the resource has no production window")
    @ApiResponse(responseCode = "403", description = "The token lacks the realm role slm-device or was not issued to "
            + "the instance's own client", content = @Content)
    @ApiResponse(responseCode = "404", description = "Service instance not found", content = @Content)
    @ApiResponse(responseCode = "503", description = "The state of the window is not known at the moment",
            content = @Content)
    ResponseEntity<DeviceProductionWindow> getProductionWindow(
            @PathVariable(name = "serviceInstanceId") UUID serviceInstanceId) throws ServiceInstanceNotFoundException;
}
