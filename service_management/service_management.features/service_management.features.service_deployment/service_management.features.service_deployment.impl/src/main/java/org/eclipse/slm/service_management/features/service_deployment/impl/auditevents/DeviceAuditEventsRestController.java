package org.eclipse.slm.service_management.features.service_deployment.impl.auditevents;

import io.swagger.v3.oas.annotations.tags.Tag;
import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEvent;
import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventBatchRejection;
import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventBatchTooLargeException;
import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventIngestResult;
import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventPage;
import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventValidationException;
import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventsRestApi;
import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventsRestApiConfig;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstanceNotFoundException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping(DeviceAuditEventsRestApiConfig.BASE_PATH)
@Tag(name = DeviceAuditEventsRestApiConfig.TAG)
public class DeviceAuditEventsRestController implements DeviceAuditEventsRestApi {

    private final DeviceAuditEventHandler handler;

    public DeviceAuditEventsRestController(DeviceAuditEventHandler handler) {
        this.handler = handler;
    }

    @Override
    public ResponseEntity<DeviceAuditEventIngestResult> reportAuditEvents(UUID serviceInstanceId,
                                                                          List<DeviceAuditEvent> events)
            throws ServiceInstanceNotFoundException {
        var result = this.handler.ingest(serviceInstanceId, events, jwt());
        return ResponseEntity.ok(result);
    }

    @Override
    public ResponseEntity<DeviceAuditEventPage> getAuditEvents(UUID serviceInstanceId, String action, Instant from,
                                                               Instant to, int page, int size)
            throws ServiceInstanceNotFoundException {
        return ResponseEntity.ok(this.handler.getEvents(serviceInstanceId, action, from, to, page, size, jwt()));
    }

    @ExceptionHandler(DeviceAuditEventValidationException.class)
    public ResponseEntity<DeviceAuditEventBatchRejection> handleValidation(DeviceAuditEventValidationException e) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(new DeviceAuditEventBatchRejection(e.getMessage(), e.getErrors()));
    }

    @ExceptionHandler(DeviceAuditEventBatchTooLargeException.class)
    public ResponseEntity<DeviceAuditEventBatchRejection> handleTooLarge(DeviceAuditEventBatchTooLargeException e) {
        return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE)
                .body(new DeviceAuditEventBatchRejection(e.getMessage(), List.of()));
    }

    private static JwtAuthenticationToken jwt() {
        return (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
    }
}
