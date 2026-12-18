package org.eclipse.slm.resource_management.common.device_interfaces;

import org.eclipse.slm.aas.submodeltemplates.aid.AidInterfaceSpec;
import org.eclipse.slm.resource_management.common.aas.submodels.aid.ResourceServiceInterfaces;
import org.eclipse.slm.resource_management.common.resources.ResourceJpaRepository;
import org.springframework.core.annotation.Order;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** The interfaces that were entered directly at the resource, for its AID (after the ones capabilities report). */
@Component
@Order(20)
public class DeviceServiceInterfaces implements ResourceServiceInterfaces {

    private static final Logger LOG = LoggerFactory.getLogger(DeviceServiceInterfaces.class);

    private final DeviceInterfaceJpaRepository repository;
    private final ResourceJpaRepository resources;

    public DeviceServiceInterfaces(DeviceInterfaceJpaRepository repository, ResourceJpaRepository resources) {
        this.repository = repository;
        this.resources = resources;
    }

    @Override
    @Transactional(readOnly = true)
    public List<AidInterfaceSpec> interfacesOf(UUID resourceId) {
        var entities = repository.findByResourceIdOrderByName(resourceId);
        if (entities.isEmpty()) {
            return List.of();
        }
        var resource = resources.findById(resourceId).orElse(null);
        if (resource == null) {
            return List.of();
        }
        var host = resource.getIp() != null && !resource.getIp().isBlank() ? resource.getIp() : resource.getHostname();
        var result = new ArrayList<AidInterfaceSpec>();
        for (var entity : entities) {
            try {
                result.add(DeviceInterfaceMapping.toSpec(DeviceInterfaceMapping.toDto(entity), host));
            } catch (IllegalArgumentException | IllegalStateException e) {
                // e.g. the resource lost its address: the other interfaces are still described
                LOG.warn("Resource [id='{}']: interface '{}' is not described: {}", resourceId, entity.getName(), e.getMessage());
            }
        }
        return result;
    }

    @Override
    @Transactional(readOnly = true)
    public Set<UUID> resourcesWithInterfaces() {
        return repository.findAllResourceIds();
    }
}
