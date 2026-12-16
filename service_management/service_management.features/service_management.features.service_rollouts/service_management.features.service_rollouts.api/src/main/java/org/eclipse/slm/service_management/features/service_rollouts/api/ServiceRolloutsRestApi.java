package org.eclipse.slm.service_management.features.service_rollouts.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.UUID;

/**
 * Fleet update / rollback: update or roll back many service instances of one service offering in one operation.
 * Rollouts are visible to their creator and to admins, and read-only to users who can access at least one of their
 * target instances (with those targets only). Pause and cancel: creator and admins; resume: creator.
 */
public interface ServiceRolloutsRestApi {

    @RequestMapping(value = "/preview", method = RequestMethod.POST)
    @Operation(summary = "Preview a rollout: the planned targets (with from / to version and skipped instances), "
            + "nothing is started or stored")
    ResponseEntity<ServiceRollout> previewServiceRollout(@RequestBody ServiceRolloutRequest request);

    @RequestMapping(value = "", method = RequestMethod.POST)
    @Operation(summary = "Create and start a rollout; it runs in the background on behalf of the creator",
            description = "400 if nothing would change or a limit is exceeded; 403 if a caller with the role slm-agent "
                    + "asks for another mode than ROLLBACK_TO_PREVIOUS (agents are also limited to few targets)")
    ResponseEntity<ServiceRollout> createServiceRollout(@RequestBody ServiceRolloutRequest request);

    @RequestMapping(value = "", method = RequestMethod.GET)
    @Operation(summary = "Get the rollouts visible to the user (created by them or with a target instance they can "
            + "access; admins: all), newest first, one page at a time")
    ResponseEntity<ServiceRolloutPage> getServiceRollouts(
            @Parameter(description = "Only rollouts of this service offering")
            @RequestParam(name = "serviceOfferingId", required = false) UUID serviceOfferingId,
            @Parameter(description = "Page number, starting at 0")
            @RequestParam(name = "page", required = false, defaultValue = "0") int page,
            @Parameter(description = "Page size (default 20, capped by the service)")
            @RequestParam(name = "size", required = false, defaultValue = "20") int size);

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
