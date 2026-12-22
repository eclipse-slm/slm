package org.eclipse.slm.resource_management.features.device_capabilities.compatibility;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.eclipse.slm.common.access.AccessMode;
import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.resource_management.common.resources.ResourcesManager;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/resources")
@Tag(name = "Capabilities")
public class CapabilityCompatibilityRestController {

    private final CapabilityCompatibilityService service;
    private final ResourcesManager resourcesManager;

    public CapabilityCompatibilityRestController(CapabilityCompatibilityService service,
                                                 ResourcesManager resourcesManager) {
        this.service = service;
        this.resourcesManager = resourcesManager;
    }

    @GetMapping(value = "/{resourceId}/capabilities/compatibility", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "getCapabilityCompatibilityOfResource",
            summary = "Tell for every capability whether it can run on the resource (from its target runtime)")
    public ResponseEntity<List<CapabilityCompatibility>> getCapabilityCompatibility(
            @PathVariable(name = "resourceId") UUID resourceId) {
        var user = UserContext.fromJwt((JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication());
        if (resourcesManager.getResourceById(resourceId, user, AccessMode.READ).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Resource [id='" + resourceId + "'] not found");
        }
        return ResponseEntity.ok(service.compatibilityOf(resourceId));
    }
}
