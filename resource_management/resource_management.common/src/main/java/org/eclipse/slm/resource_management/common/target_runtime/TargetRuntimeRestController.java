package org.eclipse.slm.resource_management.common.target_runtime;

import io.swagger.v3.oas.annotations.tags.Tag;
import org.eclipse.slm.common.access.AccessMode;
import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.common.restserver.annotations.AuthorizedAsSlmOperator;
import org.eclipse.slm.resource_management.common.resources.ResourcesManager;
import org.eclipse.slm.resource_management.common.resources.ResourcesRestApiConfig;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping(ResourcesRestApiConfig.BASE_PATH)
@Tag(name = TargetRuntimeRestApi.TAG)
public class TargetRuntimeRestController implements TargetRuntimeRestApi {

    private final TargetRuntimeService service;
    private final ResourcesManager resourcesManager;

    public TargetRuntimeRestController(TargetRuntimeService service, ResourcesManager resourcesManager) {
        this.service = service;
        this.resourcesManager = resourcesManager;
    }

    private static JwtAuthenticationToken jwt() {
        return (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
    }

    /** Spring does not serialize the reason of a ResponseStatusException; clients and the UI read {@code message}. */
    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, String>> reason(ResponseStatusException e) {
        return ResponseEntity.status(e.getStatusCode()).contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("message", e.getReason() != null ? e.getReason() : e.getStatusCode().toString()));
    }

    private void requireAccess(UUID resourceId, UserContext user, AccessMode mode) {
        if (resourcesManager.getResourceById(resourceId, user, mode).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Resource [id='" + resourceId + "'] not found");
        }
    }

    @Override
    public ResponseEntity<TargetRuntime> getTargetRuntime(UUID resourceId) {
        // 404 if the caller may not read the resource (READ is open to the system role, e.g. for checks of services)
        requireAccess(resourceId, UserContext.fromJwt(jwt()), AccessMode.READ);
        return service.find(resourceId)
                .map(ResponseEntity::ok)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "Resource [id='" + resourceId + "'] has not been profiled yet"));
    }

    /** Starts a job: only for operators (not agents or devices); read-only, so change control does not apply. */
    @Override
    @AuthorizedAsSlmOperator
    public ResponseEntity<Void> probeTargetRuntime(UUID resourceId) {
        var jwt = jwt();
        // starts a read-only job on the resource
        requireAccess(resourceId, UserContext.fromJwt(jwt), AccessMode.EXECUTE);
        var started = service.startProbe(resourceId, jwt);
        if (started == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "No probe could be started on resource [id='"
                    + resourceId + "']: no probe profiler exists or the resource has no matching remote access");
        }
        return ResponseEntity.accepted().build();
    }
}
