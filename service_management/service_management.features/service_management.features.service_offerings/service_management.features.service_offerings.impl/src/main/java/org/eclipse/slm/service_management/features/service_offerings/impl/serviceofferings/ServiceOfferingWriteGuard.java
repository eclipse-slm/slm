package org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferings;

import org.eclipse.slm.service_management.features.service_offerings.impl.servicevendors.ServiceVendorGuard.ApiKey;
import org.eclipse.slm.service_management.features.service_offerings.impl.servicevendors.ServiceVendorGuard;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.ServiceOfferingNotFoundException;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Who may change service offerings and their versions: see {@link ServiceVendorGuard}, for the vendor the offering belongs
 * to. The API key may create or update offerings, versions and bills of materials with a given id. Reading is not
 * restricted by this class.
 */
@Component
public class ServiceOfferingWriteGuard {

    private final ServiceOfferingHandler serviceOfferingHandler;

    private final ServiceVendorGuard serviceVendorGuard;

    public ServiceOfferingWriteGuard(ServiceOfferingHandler serviceOfferingHandler,
                                     ServiceVendorGuard serviceVendorGuard) {
        this.serviceOfferingHandler = serviceOfferingHandler;
        this.serviceVendorGuard = serviceVendorGuard;
    }

    /** The caller may change the offerings of the vendor. */
    public void checkVendor(UUID serviceVendorId, ApiKey apiKey) {
        this.serviceVendorGuard.check(serviceVendorId, apiKey);
    }

    /** The caller may change the stored offering, i.e. the offerings of the vendor it belongs to. */
    public void checkOffering(UUID serviceOfferingId, ApiKey apiKey) throws ServiceOfferingNotFoundException {
        var serviceOffering = this.serviceOfferingHandler.getServiceOfferingById(serviceOfferingId);
        this.checkVendor(serviceOffering.getServiceVendor().getId(), apiKey);
    }

    /** Whether the caller sees the secret values in the versions of the offering: only those who may change them. */
    public boolean maySeeSecrets(UUID serviceOfferingId) throws ServiceOfferingNotFoundException {
        var serviceOffering = this.serviceOfferingHandler.getServiceOfferingById(serviceOfferingId);
        return this.serviceVendorGuard.mayManage(serviceOffering.getServiceVendor().getId(), ApiKey.ALLOWED);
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
}
