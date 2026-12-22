package org.eclipse.slm.resource_management.common.device_interfaces;

import org.eclipse.slm.common.access.AccessMode;
import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.resource_management.common.aas.submodels.aid.ProvidedServicesChangedEvent;
import org.eclipse.slm.resource_management.common.exceptions.ResourceNotFoundException;
import org.eclipse.slm.resource_management.common.resources.BasicResource;
import org.eclipse.slm.resource_management.common.resources.ResourceJpaRepository;
import org.eclipse.slm.resource_management.common.resources.ResourcesManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DeviceInterfaceServiceTest {

    private final UUID resourceId = UUID.randomUUID();
    private final UserContext user = new UserContext(java.util.Set.of(), false, "token");
    private final DeviceInterfaceJpaRepository repository = mock(DeviceInterfaceJpaRepository.class);
    private final ResourceJpaRepository resources = mock(ResourceJpaRepository.class);
    private final ResourcesManager resourcesManager = mock(ResourcesManager.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private DeviceInterfaceService service;

    @BeforeEach
    void setUp() {
        var resource = mock(BasicResource.class);
        when(resource.getIp()).thenReturn("10.0.0.7");
        when(resources.findById(resourceId)).thenReturn(Optional.of(resource));
        when(repository.findByResourceIdOrderByName(resourceId)).thenReturn(List.of());
        when(repository.save(any())).thenAnswer(i -> i.getArgument(0));
        when(resourcesManager.getResourceById(resourceId, user, AccessMode.READ)).thenReturn(Optional.of(resource));
        service = new DeviceInterfaceService(repository, resources, resourcesManager, events);
    }

    private static DeviceInterface tcp(String name) {
        return new DeviceInterface(name, null, "tcp", null, 3000, null, null, null, null, null);
    }

    @Test
    void aCallerWithoutAccessChangesNothing() {
        when(resourcesManager.getResourceByIdOrThrow(resourceId, user)).thenThrow(new ResourceNotFoundException(resourceId));

        assertThatThrownBy(() -> service.put(resourceId, tcp("a"), user)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.replaceAll(resourceId, List.of(tcp("a")), user)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.delete(resourceId, "a", user)).isInstanceOf(ResourceNotFoundException.class);
        verify(repository, never()).save(any());
        verify(repository, never()).delete(any());
        verify(events, never()).publishEvent(any(Object.class));
    }

    @Test
    void readingNeedsOnlyReadAccessButChangingNeedsWriteAccess() {
        when(resourcesManager.getResourceByIdOrThrow(resourceId, user)).thenThrow(new ResourceNotFoundException(resourceId));

        assertThat(service.list(resourceId, user)).isEmpty();
        assertThatThrownBy(() -> service.put(resourceId, tcp("a"), user)).isInstanceOf(ResourceNotFoundException.class);
        verify(resourcesManager).getResourceById(resourceId, user, AccessMode.READ);
    }

    @Test
    void listingWithoutReadAccessIsNotFound() {
        when(resourcesManager.getResourceById(resourceId, user, AccessMode.READ)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.list(resourceId, user)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void putSavesAndPublishesTheChange() {
        service.put(resourceId, tcp("a"), user);

        verify(repository).save(any(DeviceInterfaceEntity.class));
        verify(events).publishEvent(new ProvidedServicesChangedEvent(resourceId));
    }

    @Test
    void invalidInterfacesAreRejectedBeforeAnythingIsSaved() {
        var reserved = new DeviceInterface("a", null, "http", "h", 80, "/m", null,
                List.of("https://eclipse.dev/slm/aas/purposes/prometheus-metrics"), null, null);

        assertThatThrownBy(() -> service.put(resourceId, reserved, user)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> service.replaceAll(resourceId, List.of(tcp("a"), tcp("a")), user)).hasMessageContaining("Duplicate");
        var tooMany = new ArrayList<DeviceInterface>();
        for (var i = 0; i < 51; i++) {
            tooMany.add(tcp("i" + i));
        }
        assertThatThrownBy(() -> service.replaceAll(resourceId, tooMany, user)).hasMessageContaining("At most");
        verify(repository, never()).save(any());
        verify(events, never()).publishEvent(any(Object.class));
    }

    @Test
    void anIncompleteBodyIs400AndASingleNewInterfaceRespectsTheLimit() {
        var noName = new DeviceInterface("a", null, "tcp", "h", 1, null, null, null, null,
                java.util.Arrays.asList(new DeviceInterface.DataPoint(null, null, null, null, null)));
        assertThatThrownBy(() -> service.put(resourceId, noName, user)).isInstanceOf(ResponseStatusException.class);
        var withNull = new DeviceInterface("a", null, "tcp", "h", 1, null, null, null, null, java.util.Arrays.asList((DeviceInterface.DataPoint) null));
        assertThatThrownBy(() -> service.put(resourceId, withNull, user)).isInstanceOf(ResponseStatusException.class);

        var full = new ArrayList<DeviceInterfaceEntity>();
        for (var i = 0; i < 50; i++) {
            full.add(DeviceInterfaceMapping.toEntity(resourceId, tcp("i" + i), new DeviceInterfaceEntity()));
        }
        when(repository.findByResourceIdOrderByName(resourceId)).thenReturn(full);
        when(repository.findByResourceIdAndName(resourceId, "new")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.put(resourceId, tcp("new"), user)).hasMessageContaining("At most");
        when(repository.findByResourceIdAndName(resourceId, "i1")).thenReturn(Optional.of(full.get(1)));
        service.put(resourceId, tcp("i1"), user);
        verify(repository).save(full.get(1));
    }

    @Test
    void replaceAllDeletesTheInterfacesThatAreNotInTheNewList() {
        var kept = DeviceInterfaceMapping.toEntity(resourceId, tcp("kept"), new DeviceInterfaceEntity());
        var gone = DeviceInterfaceMapping.toEntity(resourceId, tcp("gone"), new DeviceInterfaceEntity());
        when(repository.findByResourceIdOrderByName(resourceId)).thenReturn(List.of(gone, kept));

        service.replaceAll(resourceId, List.of(tcp("kept"), tcp("new")), user);

        verify(repository).delete(gone);
        verify(repository, never()).delete(kept);
        verify(repository).save(kept);
        verify(events).publishEvent(new ProvidedServicesChangedEvent(resourceId));
    }

    @Test
    void deletingAnUnknownInterfaceIs404AndTheResourceTakesItsInterfacesWithIt() {
        when(repository.findByResourceIdAndName(eq(resourceId), eq("x"))).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.delete(resourceId, "x", user)).isInstanceOf(ResponseStatusException.class)
                .satisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode().value()).isEqualTo(404));

        var event = mock(org.eclipse.slm.resource_management.common.resources.ResourceEvent.class);
        when(event.isDelete()).thenReturn(true);
        when(event.getResourceId()).thenReturn(resourceId);
        service.onResourceEvent(event);
        verify(repository).deleteByResourceId(resourceId);
    }
}
