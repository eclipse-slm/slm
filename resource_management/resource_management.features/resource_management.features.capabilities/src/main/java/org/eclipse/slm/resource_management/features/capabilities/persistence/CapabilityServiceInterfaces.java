package org.eclipse.slm.resource_management.features.capabilities.persistence;

import org.eclipse.slm.aas.submodeltemplates.aid.AidInterfaceSpec;
import org.eclipse.slm.common.providedservices.ProvidedServicesAid;
import org.eclipse.slm.resource_management.common.aas.submodels.aid.ResourceServiceInterfaces;
import org.eclipse.slm.resource_management.common.resources.ResourceJpaRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** The interfaces that the capability services of a resource reported, for its AID. */
@Component
@org.springframework.core.annotation.Order(10)
public class CapabilityServiceInterfaces implements ResourceServiceInterfaces {

    private static final Logger LOG = LoggerFactory.getLogger(CapabilityServiceInterfaces.class);

    /** Value of the qualifier {@value ProvidedServicesAid#SOURCE_QUALIFIER_TYPE}: {@code capability:<capability id>}. */
    public static final String SOURCE_PREFIX = "capability:";

    private final CapabilityServiceJpaRepository capabilityServices;
    private final ResourceJpaRepository resources;

    public CapabilityServiceInterfaces(CapabilityServiceJpaRepository capabilityServices, ResourceJpaRepository resources) {
        this.capabilityServices = capabilityServices;
        this.resources = resources;
    }

    @Override
    @Transactional(readOnly = true)
    public List<AidInterfaceSpec> interfacesOf(UUID resourceId) {
        var services = capabilityServices.findByResourceId(resourceId).stream()
                .filter(e -> e.getProvidedServices() != null && e.getProvidedServices().hasInterfaces())
                .sorted(Comparator.comparing(e -> String.valueOf(e.getCapabilityId())))
                .toList();
        if (services.isEmpty()) {
            return List.of();
        }
        var resource = resources.findById(resourceId).orElse(null);
        if (resource == null) {
            return List.of();
        }
        var host = resource.getIp() != null && !resource.getIp().isBlank() ? resource.getIp() : resource.getHostname();
        if (host == null || host.isBlank()) {
            LOG.warn("Resource [id='{}'] has neither IP nor host name, its service interfaces are not described", resourceId);
            return List.of();
        }
        var result = new ArrayList<AidInterfaceSpec>();
        var idShorts = new java.util.HashSet<String>();
        for (var service : services) {
            for (var spec : ProvidedServicesAid.toInterfaces(service.getProvidedServices(), host,
                    SOURCE_PREFIX + service.getCapabilityId())) {
                // the install rejects collisions; older data must still give a valid submodel
                if (idShorts.add(spec.idShort())) {
                    result.add(spec);
                } else {
                    LOG.warn("Resource [id='{}']: interface '{}' is reported twice, only the first is described",
                            resourceId, spec.idShort());
                }
            }
        }
        return result;
    }

    @Override
    @Transactional(readOnly = true)
    public Set<UUID> resourcesWithInterfaces() {
        return capabilityServices.findByProvidedServicesIsNotNull().stream()
                .filter(e -> e.getResourceId() != null && e.getProvidedServices().hasInterfaces())
                .map(CapabilityServiceEntity::getResourceId)
                .collect(Collectors.toSet());
    }
}
