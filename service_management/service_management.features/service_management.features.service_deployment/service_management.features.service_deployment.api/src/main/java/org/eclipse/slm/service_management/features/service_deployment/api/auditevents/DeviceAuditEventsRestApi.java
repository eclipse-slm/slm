package org.eclipse.slm.service_management.features.service_deployment.api.auditevents;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstanceNotFoundException;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Audit events that devices report late (store-and-forward), e.g. a local guard on an edge device that applied,
 * rolled back or blocked changes on its own while it was offline. Mounted below the service instances API
 * ({@link DeviceAuditEventsRestApiConfig#BASE_PATH}).
 */
public interface DeviceAuditEventsRestApi {

    @RequestMapping(value = "/{serviceInstanceId}/audit-events", method = RequestMethod.POST)
    @Operation(summary = "Report audit events of a device for a service instance (store-and-forward)",
            description = "Validates the whole batch first: if any event is invalid, nothing is stored and the "
                    + "response lists the errors per event (HTTP 400), so the device keeps the batch and can fix "
                    + "or drop the invalid entries. Idempotent over eventId per service instance: events that are "
                    + "already stored are reported as duplicates (same content) or conflicts (other content) and not "
                    + "stored again. Every accepted event is also appended to the change log (provenance) of the "
                    + "service instance. Works after the undeployment of the instance as well. Bound to the service "
                    + "instance: requires a token of the instance's own Keycloak client slm-service-<serviceInstanceId> "
                    + "(claim azp) with the realm role slm-device; the credentials come from the deployment variables "
                    + "SLM_TOKEN_URL, SLM_CLIENT_ID and SLM_CLIENT_SECRET. No group membership is needed and no other "
                    + "identity may report for the instance.")
    @ApiResponse(responseCode = "200", description = "Batch accepted",
            content = @Content(schema = @Schema(implementation = DeviceAuditEventIngestResult.class)))
    @ApiResponse(responseCode = "400", description = "At least one event is invalid; nothing was stored",
            content = @Content(schema = @Schema(implementation = DeviceAuditEventBatchRejection.class)))
    @ApiResponse(responseCode = "404", description = "Service instance not found",
            content = @Content)
    @ApiResponse(responseCode = "403", description = "Not authenticated with a Keycloak access token (e.g. API key), "
            + "the token lacks the realm role slm-device, or it was not issued to the instance's own client "
            + "slm-service-<serviceInstanceId> (claim azp)",
            content = @Content(schema = @Schema(implementation = DeviceAuditEventBatchRejection.class)))
    @ApiResponse(responseCode = "413", description = "Batch has more events or bytes than allowed; split it",
            content = @Content(schema = @Schema(implementation = DeviceAuditEventBatchRejection.class)))
    @ApiResponse(responseCode = "429", description = "Rate limit of the service instance exceeded (counts all submitted events, also of rejected batches); retry after the "
            + "seconds in the Retry-After header",
            content = @Content(schema = @Schema(implementation = DeviceAuditEventBatchRejection.class)))
    @ApiResponse(responseCode = "507", description = "Maximum number of stored events of the service instance reached",
            content = @Content(schema = @Schema(implementation = DeviceAuditEventBatchRejection.class)))
    @ApiResponse(responseCode = "500", description = "An event could not be stored; events before it in the batch "
            + "may be stored, resend the batch (stored events are reported as duplicates)",
            content = @Content(schema = @Schema(implementation = DeviceAuditEventBatchRejection.class)))
    ResponseEntity<DeviceAuditEventIngestResult> reportAuditEvents(
            @PathVariable(name = "serviceInstanceId") UUID serviceInstanceId,
            @RequestBody List<DeviceAuditEvent> events
    ) throws ServiceInstanceNotFoundException;

    @RequestMapping(value = "/{serviceInstanceId}/audit-events", method = RequestMethod.GET)
    @Operation(summary = "Get the audit events reported by devices for a service instance",
            description = "Paged, newest (occurredAt) first. Readable by callers with access to the service "
                    + "instance and by the instance's own client slm-service-<serviceInstanceId> (claim azp, realm "
                    + "role slm-device).")
    @ApiResponse(responseCode = "200", description = "One page of events")
    @ApiResponse(responseCode = "404", description = "Service instance not found or not accessible",
            content = @Content)
    ResponseEntity<DeviceAuditEventPage> getAuditEvents(
            @PathVariable(name = "serviceInstanceId") UUID serviceInstanceId,
            @Parameter(description = "Only events with this action")
            @RequestParam(name = "action", required = false) String action,
            @Parameter(description = "Only events that occurred at or after this time (ISO-8601)")
            @RequestParam(name = "from", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @Parameter(description = "Only events that occurred before this time (ISO-8601)")
            @RequestParam(name = "to", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @Parameter(description = "Page number, starting at 0")
            @RequestParam(name = "page", required = false, defaultValue = "0") int page,
            @Parameter(description = "Page size (capped by the configured maximum)")
            @RequestParam(name = "size", required = false, defaultValue = "100") int size
    ) throws ServiceInstanceNotFoundException;
}
