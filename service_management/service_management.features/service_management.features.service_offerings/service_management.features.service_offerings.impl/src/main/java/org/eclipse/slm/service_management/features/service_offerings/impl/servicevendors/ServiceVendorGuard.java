package org.eclipse.slm.service_management.features.service_offerings.impl.servicevendors;

import org.eclipse.slm.service_management.features.service_offerings.api.servicevendors.exceptions.ServiceVendorAccessDenied;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Who may manage what belongs to a service vendor (offerings, versions, repositories): administrators and the
 * developers of this vendor. The API key of the service only where the initializer needs it.
 */
@Component
public class ServiceVendorGuard {

    /** Whether a call may also be made with the API key of the service. */
    public enum ApiKey { ALLOWED, REFUSED }

    private static final String ADMIN_AUTHORITY = "ROLE_slm-admin";

    private static final String API_KEY_AUTHORITY = "API_KEY";

    private final ServiceVendorRepository serviceVendorRepository;

    public ServiceVendorGuard(ServiceVendorRepository serviceVendorRepository) {
        this.serviceVendorRepository = serviceVendorRepository;
    }

    /** @throws ServiceVendorAccessDenied if the caller may not manage the vendor */
    public void check(UUID serviceVendorId, ApiKey apiKey) {
        if (!this.mayManage(serviceVendorId, apiKey)) {
            throw new ServiceVendorAccessDenied("Only administrators and developers of service vendor '" + serviceVendorId
                    + "' may manage its service offerings and repositories");
        }
    }

    /** Whether the caller may manage the vendor, e.g. to see what only its developers may see */
    public boolean mayManage(UUID serviceVendorId, ApiKey apiKey) {
        return this.mayManage(SecurityContextHolder.getContext().getAuthentication(), serviceVendorId, apiKey);
    }

    private boolean mayManage(Authentication authentication, UUID serviceVendorId, ApiKey apiKey) {
        if (authentication instanceof JwtAuthenticationToken jwtAuthenticationToken) {
            return hasAuthority(authentication, ADMIN_AUTHORITY)
                    || this.serviceVendorRepository.getServiceVendorsOfDeveloper(jwtAuthenticationToken).contains(serviceVendorId);
        }
        return apiKey == ApiKey.ALLOWED && authentication != null && hasAuthority(authentication, API_KEY_AUTHORITY);
    }

    private static boolean hasAuthority(Authentication authentication, String authority) {
        return authentication.getAuthorities().stream().anyMatch(granted -> authority.equals(granted.getAuthority()));
    }
}
