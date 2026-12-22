package org.eclipse.slm.resource_management.common.aas.submodels.aid;

import org.eclipse.slm.aas.submodeltemplates.aid.AidInterfaceSpec;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * The interfaces of the services that run on resources, as reported by playbooks ({@code slm_services}). Implemented
 * by the capabilities feature; the AID submodel of a resource is built from it.
 */
public interface ResourceServiceInterfaces {

    /** The interfaces of the services on the resource; empty if there are none (or the resource does not exist). */
    List<AidInterfaceSpec> interfacesOf(UUID resourceId);

    /** The resources that have at least one interface. */
    Set<UUID> resourcesWithInterfaces();
}
