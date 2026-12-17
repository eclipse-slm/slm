package org.eclipse.slm.service_management.features.service_deployment.impl.auditevents;

import io.swagger.v3.oas.annotations.tags.Tag;
import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEvent;
import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventBatchRejection;
import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventBatchTooLargeException;
import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventIngestResult;
import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventPage;
import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventRateLimitException;
import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventStorageException;
import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventStorageLimitException;
import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventValidationException;
import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventsRestApi;
import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventsRestApiConfig;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstanceNotFoundException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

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

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<DeviceAuditEventBatchRejection> handleAccessDenied(AccessDeniedException e) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(new DeviceAuditEventBatchRejection(e.getMessage(), List.of()));
    }

    @ExceptionHandler(DeviceAuditEventBatchTooLargeException.class)
    public ResponseEntity<DeviceAuditEventBatchRejection> handleTooLarge(DeviceAuditEventBatchTooLargeException e) {
        return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE)
                .body(new DeviceAuditEventBatchRejection(e.getMessage(), List.of()));
    }

    @ExceptionHandler(DeviceAuditEventRateLimitException.class)
    public ResponseEntity<DeviceAuditEventBatchRejection> handleRateLimit(DeviceAuditEventRateLimitException e) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, String.valueOf(e.getRetryAfterSeconds()))
                .body(new DeviceAuditEventBatchRejection(e.getMessage(), List.of()));
    }

    @ExceptionHandler(DeviceAuditEventStorageException.class)
    public ResponseEntity<DeviceAuditEventBatchRejection> handleStorageFailure(DeviceAuditEventStorageException e) {
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(new DeviceAuditEventBatchRejection(e.getMessage(), List.of()));
    }

    @ExceptionHandler(DeviceAuditEventStorageLimitException.class)
    public ResponseEntity<DeviceAuditEventBatchRejection> handleStorageLimit(DeviceAuditEventStorageLimitException e) {
        return ResponseEntity.status(HttpStatus.INSUFFICIENT_STORAGE)
                .body(new DeviceAuditEventBatchRejection(e.getMessage(), List.of()));
    }

    /**
     * Device audit events need a Keycloak access token: access and submittedBy come from its claims. Other
     * authentications (e.g. the API key of the SLM) are refused with 403 instead of failing.
     */
    private static JwtAuthenticationToken jwt() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication instanceof JwtAuthenticationToken jwt) {
            return jwt;
        }
        throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                "Device audit events require a Keycloak access token (JWT); other authentication (e.g. API key) is not supported");
    }
}
