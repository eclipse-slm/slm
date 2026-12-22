package org.eclipse.slm.resource_management.common.device_interfaces;

import org.eclipse.slm.common.access.AccessMode;
import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.resource_management.common.exceptions.ResourceNotFoundException;
import org.eclipse.slm.resource_management.common.aas.submodels.aid.ProvidedServicesChangedEvent;
import org.eclipse.slm.resource_management.common.resources.ResourceEvent;
import org.eclipse.slm.resource_management.common.resources.ResourceJpaRepository;
import org.eclipse.slm.resource_management.common.resources.ResourcesManager;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Lazy;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.HashSet;
import java.util.List;
import java.util.UUID;

/**
 * Maintains the interfaces of a resource that were entered directly. Every change is validated, stored and published
 * as {@link ProvidedServicesChangedEvent}, so that the AID of the resource follows.
 */
@Service
public class DeviceInterfaceService {

    private final DeviceInterfaceJpaRepository repository;
    private final ResourceJpaRepository resources;
    private final ResourcesManager resourcesManager;
    private final ApplicationEventPublisher events;

    public DeviceInterfaceService(DeviceInterfaceJpaRepository repository, ResourceJpaRepository resources,
                                  @Lazy ResourcesManager resourcesManager, ApplicationEventPublisher events) {
        this.repository = repository;
        this.resources = resources;
        this.resourcesManager = resourcesManager;
        this.events = events;
    }

    @Transactional(readOnly = true)
    public List<DeviceInterface> list(UUID resourceId, UserContext user) {
        // reading needs only read access; changing interfaces needs the right to change the resource (updateResource)
        resourcesManager.getResourceById(resourceId, user, AccessMode.READ)
                .orElseThrow(() -> new ResourceNotFoundException(resourceId));
        return repository.findByResourceIdOrderByName(resourceId).stream().map(DeviceInterfaceMapping::toDto).toList();
    }

    /** Replaces all interfaces of the resource. */
    @Transactional
    public List<DeviceInterface> replaceAll(UUID resourceId, List<DeviceInterface> interfaces, UserContext user) {
        resourcesManager.getResourceByIdOrThrow(resourceId, user);
        if (interfaces.size() > DeviceInterfaceMapping.MAX_INTERFACES) {
            throw badRequest("At most " + DeviceInterfaceMapping.MAX_INTERFACES + " interfaces per resource");
        }
        var names = new HashSet<String>();
        for (var itf : interfaces) {
            validate(resourceId, itf);
            if (!names.add(itf.name())) {
                throw badRequest("Duplicate interface name '" + itf.name() + "'");
            }
        }
        var existing = repository.findByResourceIdOrderByName(resourceId);
        existing.stream().filter(e -> !names.contains(e.getName())).forEach(repository::delete);
        repository.flush();
        for (var itf : interfaces) {
            var entity = existing.stream().filter(e -> e.getName().equals(itf.name())).findFirst()
                    .orElseGet(DeviceInterfaceEntity::new);
            repository.save(DeviceInterfaceMapping.toEntity(resourceId, itf, entity));
        }
        events.publishEvent(new ProvidedServicesChangedEvent(resourceId));
        return list(resourceId, user);
    }

    /** Creates or replaces the interface with the name. */
    @Transactional
    public DeviceInterface put(UUID resourceId, DeviceInterface itf, UserContext user) {
        resourcesManager.getResourceByIdOrThrow(resourceId, user);
        validate(resourceId, itf);
        var existing = repository.findByResourceIdAndName(resourceId, itf.name());
        if (existing.isEmpty() && repository.findByResourceIdOrderByName(resourceId).size() >= DeviceInterfaceMapping.MAX_INTERFACES) {
            throw badRequest("At most " + DeviceInterfaceMapping.MAX_INTERFACES + " interfaces per resource");
        }
        var entity = existing.orElseGet(DeviceInterfaceEntity::new);
        var saved = repository.save(DeviceInterfaceMapping.toEntity(resourceId, itf, entity));
        events.publishEvent(new ProvidedServicesChangedEvent(resourceId));
        return DeviceInterfaceMapping.toDto(saved);
    }

    @Transactional
    public void delete(UUID resourceId, String name, UserContext user) {
        resourcesManager.getResourceByIdOrThrow(resourceId, user);
        var entity = repository.findByResourceIdAndName(resourceId, name).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Resource [id='" + resourceId + "'] has no interface '" + name + "'"));
        repository.delete(entity);
        events.publishEvent(new ProvidedServicesChangedEvent(resourceId));
    }

    /** The interfaces go with the resource (the AID is removed by the AAS handler of the resource). */
    @EventListener
    @Transactional
    public void onResourceEvent(ResourceEvent event) {
        if (event.isDelete()) {
            repository.deleteByResourceId(event.getResourceId());
        }
    }

    private void validate(UUID resourceId, DeviceInterface itf) {
        var resource = resources.findById(resourceId).orElseThrow();
        var host = resource.getIp() != null && !resource.getIp().isBlank() ? resource.getIp() : resource.getHostname();
        try {
            DeviceInterfaceMapping.toSpec(itf, host);
        } catch (IllegalArgumentException | NullPointerException e) {
            throw badRequest(e instanceof NullPointerException ? "The interface is incomplete" : e.getMessage());
        }
    }

    private static ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
