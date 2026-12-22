package org.eclipse.slm.resource_management.features.capabilities.providers;

import io.swagger.v3.oas.annotations.tags.Tag;
import org.eclipse.slm.common.access.AccessControlService;
import org.eclipse.slm.common.access.AccessMode;
import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.resource_management.common.access.AccessControlObjectType;
import org.eclipse.slm.resource_management.features.capabilities.model.CapabilityService;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Optional;

@RestController
@RequestMapping(ProvidersRestApiConfig.BASE_PATH)
@Tag(name = ProvidersRestApiConfig.TAG)
public class ProvidersRestController implements ProvidersRestApi {
    private final ServiceHosterHandler serviceHosterHandler;
    private final AccessControlService accessControlService;

    public ProvidersRestController(ServiceHosterHandler serviceHosterHandler,
                                   AccessControlService accessControlService) {
        this.serviceHosterHandler = serviceHosterHandler;
        this.accessControlService = accessControlService;
    }

    /**
     * Only the service hosters the caller may run jobs on: the service management resolves the target of a deployment
     * here with the token of the caller, so this is the access check for the target resource.
     */
    @Override
    public List<ServiceHoster> getServiceHosters(ServiceHosterFilter filter) {
        var user = UserContext.fromJwt((JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication());
        return this.serviceHosterHandler.getServiceHosters(Optional.ofNullable(filter)).stream()
                .filter(hoster -> this.mayUse(hoster.getCapabilityService(), user))
                .toList();
    }

    /** Access to the resource, or to the capability service itself (a cluster, or shared with an owner group). */
    private boolean mayUse(CapabilityService service, UserContext user) {
        return this.accessControlService.hasAccess(AccessControlObjectType.CAPABILITY_SERVICE, service.getServiceId(),
                    user, AccessMode.EXECUTE)
                || (service.getResourceId() != null && this.accessControlService.hasAccess(
                    AccessControlObjectType.RESOURCE, service.getResourceId(), user, AccessMode.EXECUTE));
    }
}
