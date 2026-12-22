package org.eclipse.slm.resource_management.common.production_windows;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.UUID;

/** State of the production windows for services that start jobs on resources (paths below {@code /resources}). */
public interface ProductionWindowStateRestApi {

    String TAG = "Production Windows";

    /**
     * @param profileId evaluate this profile instead of the assigned one, for a job that already waits for it
     *                  (services of the SLM and administrators only)
     */
    @RequestMapping(value = "/production-windows/resources/{resourceId}/state", method = RequestMethod.GET)
    @Operation(operationId = "getProductionWindowState",
            summary = "State of the production window of a resource now; without a profileId in the answer it has none")
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "404", description = "Resource not found or not accessible", content = @Content)
    @ApiResponse(responseCode = "410", description = "The profile given was deleted", content = @Content)
    ResponseEntity<ProductionWindowState> getProductionWindowState(
            @PathVariable(name = "resourceId") UUID resourceId,
            @RequestParam(name = "profileId", required = false) UUID profileId);
}
