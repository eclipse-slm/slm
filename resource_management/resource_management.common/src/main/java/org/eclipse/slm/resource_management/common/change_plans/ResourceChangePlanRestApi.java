package org.eclipse.slm.resource_management.common.change_plans;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;

import java.util.UUID;

/** Plans that need a change request (paths below {@code /resources}), only for the services of the SLM. */
public interface ResourceChangePlanRestApi {

    String TAG = "Resource Change Plans";

    @Schema(name = "ResourceChangePlanStart")
    record Start(UUID changeRequestId) {
    }

    @Schema(name = "ResourceChangePlanEnd")
    record End(UUID changeRequestId, ResourceChangePlanOutcome outcome, String reason) {
    }

    @RequestMapping(value = "/change-plans/{type}/{id}", method = RequestMethod.GET)
    @Operation(operationId = "getResourceChangePlan", summary = "What a planned change of resources does")
    ResponseEntity<ResourceChangePlan> getResourceChangePlan(@PathVariable(name = "type") String type,
                                                             @PathVariable(name = "id") String id);

    @RequestMapping(value = "/change-plans/{type}/{id}/status", method = RequestMethod.GET)
    @Operation(operationId = "getResourceChangePlanStatus", summary = "How far a planned change is")
    ResponseEntity<ResourceChangePlanStatus> getResourceChangePlanStatus(@PathVariable(name = "type") String type,
                                                                         @PathVariable(name = "id") String id);

    @RequestMapping(value = "/change-plans/{type}/{id}/start", method = RequestMethod.POST)
    @Operation(operationId = "startResourceChangePlan", summary = "Start a plan whose change request was approved")
    ResponseEntity<Void> startResourceChangePlan(@PathVariable(name = "type") String type,
                                                 @PathVariable(name = "id") String id, @RequestBody Start start);

    @RequestMapping(value = "/change-plans/{type}/{id}/end", method = RequestMethod.POST)
    @Operation(operationId = "endResourceChangePlan", summary = "End a plan whose change request is not executed")
    ResponseEntity<Void> endResourceChangePlan(@PathVariable(name = "type") String type,
                                               @PathVariable(name = "id") String id, @RequestBody End end);
}
