package org.eclipse.slm.resource_management.features.production_windows;

import io.swagger.v3.oas.annotations.tags.Tag;
import org.eclipse.slm.common.access.AccessControlService;
import org.eclipse.slm.common.access.AccessMode;
import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.common.restserver.annotations.AuthorizedAsSlmUser;
import org.eclipse.slm.resource_management.common.access.AccessControlObjectType;
import org.eclipse.slm.resource_management.common.exceptions.ResourceNotFoundException;
import org.eclipse.slm.resource_management.common.production_windows.ProductionWindowState;
import org.eclipse.slm.resource_management.common.production_windows.ProductionWindowStateRestApi;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** Whether the production window of a resource is open: for users who can access it and the services of the SLM. */
@RestController
@RequestMapping("/resources")
@Tag(name = ProductionWindowStateRestApi.TAG)
public class ProductionWindowStateRestController implements ProductionWindowStateRestApi {

    private final ProductionWindows productionWindows;
    private final AccessControlService accessControlService;

    public ProductionWindowStateRestController(ProductionWindows productionWindows,
                                               AccessControlService accessControlService) {
        this.productionWindows = productionWindows;
        this.accessControlService = accessControlService;
    }

    @Override
    @AuthorizedAsSlmUser
    public ResponseEntity<ProductionWindowState> getProductionWindowState(UUID resourceId, UUID profileId) {
        var user = UserContext.fromJwt((JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication());
        if (!this.accessControlService.hasAccess(AccessControlObjectType.RESOURCE, resourceId, user, AccessMode.READ)) {
            throw new ResourceNotFoundException(resourceId);
        }
        if (profileId == null) {
            return ResponseEntity.ok(this.productionWindows.stateOf(resourceId));
        }
        if (!user.isAdmin() && !user.isSystem()) {
            throw new AccessDeniedException("Only administrators can evaluate another profile");
        }
        return ResponseEntity.ok(this.productionWindows.stateOf(resourceId, profileId));
    }
}
