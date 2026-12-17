package org.eclipse.slm.service_management.features.service_offerings.impl.aas;

import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersion;

/**
 * Called by {@link AasHandler} after it created (or re-created at start) the shell of a service offering version and
 * its standard submodels, so further submodels can be added to the shell. Beans implementing it are called in their
 * {@link org.springframework.core.annotation.Order}; an exception of one is logged and does not stop the others.
 */
public interface ServiceOfferingVersionShellListener {

    void onShellCreated(ServiceOfferingVersion serviceOfferingVersion);
}
