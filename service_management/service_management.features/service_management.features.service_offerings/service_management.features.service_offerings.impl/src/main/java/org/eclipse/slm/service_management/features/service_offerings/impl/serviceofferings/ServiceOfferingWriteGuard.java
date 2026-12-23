package org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferings;

import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.ServiceOfferingNotFoundException;
import org.eclipse.slm.service_management.features.service_offerings.api.servicevendors.exceptions.ServiceVendorAccessDenied;
import org.eclipse.slm.service_management.features.service_offerings.impl.servicevendors.ServiceVendorRepository;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Who may change service offerings and their versions: administrators and the developers of the service vendor the
 * offering belongs to. The API key of the service may only do what the initializer needs (create or update offerings,
 * versions and bills of materials with a given id). Reading is not restricted by this class.
 */
@Component
public class ServiceOfferingWriteGuard {

    /** Whether a call may also be made with the API key of the service. */
    public enum ApiKey { ALLOWED, REFUSED }

    private static final String ADMIN_AUTHORITY = "ROLE_slm-admin";

    private static final String API_KEY_AUTHORITY = "API_KEY";

    private final ServiceOfferingHandler serviceOfferingHandler;

    private final ServiceVendorRepository serviceVendorRepository;

    public ServiceOfferingWriteGuard(ServiceOfferingHandler serviceOfferingHandler,
                                     ServiceVendorRepository serviceVendorRepository) {
        this.serviceOfferingHandler = serviceOfferingHandler;
        this.serviceVendorRepository = serviceVendorRepository;
    }

    /** The caller may change the offerings of the vendor. */
    public void checkVendor(UUID serviceVendorId, ApiKey apiKey) {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!this.mayWrite(authentication, serviceVendorId, apiKey)) {
            throw new ServiceVendorAccessDenied("Only administrators and developers of service vendor '" + serviceVendorId
                    + "' may change its service offerings");
        }
    }

    /** The caller may change the stored offering, i.e. the offerings of the vendor it belongs to. */
    public void checkOffering(UUID serviceOfferingId, ApiKey apiKey) throws ServiceOfferingNotFoundException {
        var serviceOffering = this.serviceOfferingHandler.getServiceOfferingById(serviceOfferingId);
        this.checkVendor(serviceOffering.getServiceVendor().getId(), apiKey);
    }

    /**
     * The caller may create the offering or update the stored one. An update can move the offering to another vendor,
     * so both the current and the new vendor are checked.
     */
    public void checkCreateOrUpdate(UUID serviceOfferingId, UUID newServiceVendorId, ApiKey apiKey) {
        try {
            this.checkOffering(serviceOfferingId, apiKey);
        } catch (ServiceOfferingNotFoundException e) {
            // Does not exist yet: only the vendor it is created for counts
        }
        this.checkVendor(newServiceVendorId, apiKey);
    }

    private boolean mayWrite(Authentication authentication, UUID serviceVendorId, ApiKey apiKey) {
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
