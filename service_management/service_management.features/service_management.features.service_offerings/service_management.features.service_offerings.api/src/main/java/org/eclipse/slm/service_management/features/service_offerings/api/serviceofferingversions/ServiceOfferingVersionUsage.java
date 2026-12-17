package org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions;

import java.util.UUID;

/**
 * Tells whether a service offering version is already in use (ordered, instantiated or approved for an order). The
 * files of such a version must not be replaced anymore: a new version has to be created instead. Implemented by the
 * modules that know about orders; the files of a version can be replaced as long as no implementation reports usage.
 */
public interface ServiceOfferingVersionUsage {
    boolean isInUse(UUID serviceOfferingVersionId);
}
