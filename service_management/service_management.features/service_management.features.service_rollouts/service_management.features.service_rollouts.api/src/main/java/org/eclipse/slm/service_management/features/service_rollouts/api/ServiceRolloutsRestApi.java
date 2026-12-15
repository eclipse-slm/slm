package org.eclipse.slm.service_management.features.service_rollouts.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;
import java.util.UUID;

/**
 * Fleet update / rollback: update or roll back many service instances of one service offering in one operation.
 * Rollouts are visible to their creator and to admins.
 */
public interface ServiceRolloutsRestApi {

    @RequestMapping(value = "/preview", method = RequestMethod.POST)
    @Operation(summary = "Preview a rollout: the planned targets (with from / to version and skipped instances), "
            + "nothing is started or stored")
    ResponseEntity<ServiceRollout> previewServiceRollout(@RequestBody ServiceRolloutRequest request);

    @RequestMapping(value = "", method = RequestMethod.POST)
    @Operation(summary = "Create and start a rollout; it runs in the background on behalf of the creator")
    ResponseEntity<ServiceRollout> createServiceRollout(@RequestBody ServiceRolloutRequest request);

    @RequestMapping(value = "", method = RequestMethod.GET)
    @Operation(summary = "Get the rollouts of the user (admins: all), newest first")
    ResponseEntity<List<ServiceRollout>> getServiceRollouts(
            @Parameter(description = "Only rollouts of this service offering")
            @RequestParam(name = "serviceOfferingId", required = false) UUID serviceOfferingId);

    @RequestMapping(value = "/{serviceRolloutId}", method = RequestMethod.GET)
    @Operation(summary = "Get a rollout with its targets")
    ResponseEntity<ServiceRollout> getServiceRollout(
            @PathVariable(name = "serviceRolloutId") UUID serviceRolloutId) throws ServiceRolloutNotFoundException;

    @RequestMapping(value = "/{serviceRolloutId}/pause", method = RequestMethod.POST)
    @Operation(summary = "Pause a rollout: no new targets are started, running ones finish")
    ResponseEntity<ServiceRollout> pauseServiceRollout(
            @PathVariable(name = "serviceRolloutId") UUID serviceRolloutId) throws ServiceRolloutNotFoundException;

    @RequestMapping(value = "/{serviceRolloutId}/resume", method = RequestMethod.POST)
    @Operation(summary = "Resume a paused rollout (creator only): failures so far no longer count towards maxFailures, "
            + "the rollout continues with the authorization of this request")
    ResponseEntity<ServiceRollout> resumeServiceRollout(
            @PathVariable(name = "serviceRolloutId") UUID serviceRolloutId) throws ServiceRolloutNotFoundException;

    @RequestMapping(value = "/{serviceRolloutId}/cancel", method = RequestMethod.POST)
    @Operation(summary = "Cancel a rollout: pending targets are skipped, running ones finish")
    ResponseEntity<ServiceRollout> cancelServiceRollout(
            @PathVariable(name = "serviceRolloutId") UUID serviceRolloutId) throws ServiceRolloutNotFoundException;
}
