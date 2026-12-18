package org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.eclipse.slm.common.utils.keycloak.KeycloakTokenUtil;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

/**
 * Objects of this service that a group owns (is a subject of their access policy). Only for admins and the internal
 * backend services: the platform management asks before it deletes a shared user group.
 */
@RestController
@RequestMapping("/owner-groups")
@Tag(name = "Owner Groups")
public class OwnerGroupUsageRestController {

    /** Parent group of the service accounts of the internal SLM services. */
    static final String BACKEND_SERVICES_GROUP_PREFIX = "/backendServices/";

    private final OwnerGroupUsage ownerGroupUsage;

    public OwnerGroupUsageRestController(OwnerGroupUsage ownerGroupUsage) {
        this.ownerGroupUsage = ownerGroupUsage;
    }

    @GetMapping(value = "/usage", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Count the objects per type that the group owns (admins and backend services only)")
    public ResponseEntity<Map<String, Long>> getOwnerGroupUsage(@RequestParam(name = "group") String fullPathGroupId) {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof JwtAuthenticationToken jwt)
                || !(KeycloakTokenUtil.isAdmin(jwt) || isInternalBackendService(jwt))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only admins and backend services");
        }
        return ResponseEntity.ok(this.ownerGroupUsage.countObjectsByType(fullPathGroupId));
    }

    /** Service account token ({@code client_id} claim) of one of the SLM services (group below /backendServices). */
    static boolean isInternalBackendService(JwtAuthenticationToken jwt) {
        return jwt.getToken().hasClaim("client_id")
                && KeycloakTokenUtil.getGroups(jwt).stream().anyMatch(g -> g.startsWith(BACKEND_SERVICES_GROUP_PREFIX));
    }
}
