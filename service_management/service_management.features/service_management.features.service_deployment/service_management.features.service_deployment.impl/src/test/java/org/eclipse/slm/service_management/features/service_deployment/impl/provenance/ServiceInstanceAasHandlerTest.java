package org.eclipse.slm.service_management.features.service_deployment.impl.provenance;

import feign.RetryableException;
import org.eclipse.slm.aas.clients.core.error.NotFoundException;
import org.eclipse.slm.aas.clients.shellrepository.AasRepositoryClient;
import org.eclipse.slm.aas.clients.shellrepository.AasRepositoryClientFactory;
import org.eclipse.slm.aas.clients.shellservice.AasServiceClient;
import org.eclipse.slm.aas.clients.submodelregistry.SubmodelRegistryClient;
import org.eclipse.slm.aas.clients.submodelregistry.SubmodelRegistryClientFactory;
import org.eclipse.slm.aas.server.core.endpoint.AasEndpoint;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstance;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancePersistence;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceOffering;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersion;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions.ServiceOfferingVersionJpaRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class ServiceInstanceAasHandlerTest {

    private final AasRepositoryClient aasRepository = mock(AasRepositoryClient.class);
    private final AasServiceClient shell = mock(AasServiceClient.class);
    private final SubmodelRegistryClient submodelRegistry = mock(SubmodelRegistryClient.class);
    private final AasEndpoint endpoint = mock(AasEndpoint.class);
    private final ServiceInstancePersistence persistence = mock(ServiceInstancePersistence.class);
    private final InstanceProvenanceService provenance = mock(InstanceProvenanceService.class);
    private final ServiceOfferingVersionJpaRepository versions = mock(ServiceOfferingVersionJpaRepository.class);
    private ServiceInstanceAasHandler handler;

    private final UUID instanceId = UUID.randomUUID();
    private final UUID resourceId = UUID.randomUUID();
    private final UUID versionId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        var aasFactory = mock(AasRepositoryClientFactory.class, RETURNS_DEEP_STUBS);
        when(aasFactory.clientBuilder().apiVersion(any()).build()).thenReturn(aasRepository);
        var registryFactory = mock(SubmodelRegistryClientFactory.class, RETURNS_DEEP_STUBS);
        when(registryFactory.clientBuilder().apiVersion(any()).build()).thenReturn(submodelRegistry);
        when(endpoint.submodelUrl(any(), anyMap(), anyString())).thenReturn("https://slm.example/submodel");
        when(aasRepository.shell(anyString())).thenReturn(shell);
        handler = new ServiceInstanceAasHandler(aasFactory, registryFactory, endpoint, persistence, provenance, versions,
                "https://slm.example");
    }

    private void knownProvenance() {
        var row = mock(InstanceProvenanceEntity.class);
        when(row.getResourceId()).thenReturn(resourceId);
        when(row.getServiceOfferingVersionId()).thenReturn(versionId);
        when(provenance.find(instanceId)).thenReturn(Optional.of(row));
        var offering = new ServiceOffering();
        offering.setName("offering");
        when(versions.findById(versionId)).thenReturn(Optional.of(new ServiceOfferingVersion(versionId, offering, "1.0.0", null)));
    }

    @Test
    void ensureAasCreatesShellReferencesAndRegistersBothSubmodels() {
        knownProvenance();
        handler.ensureAas(instanceId);

        verify(aasRepository).upsertShell(any());
        verify(shell, times(2)).postSubmodelReference(any());
        verify(submodelRegistry, times(2)).upsertSubmodelDescriptor(any());
    }

    @Test
    void ensureAasWithoutProvenanceRowOrResourceDoesNothing() {
        when(provenance.find(instanceId)).thenReturn(Optional.empty());
        handler.ensureAas(instanceId);
        verifyNoInteractions(aasRepository, submodelRegistry);
    }

    @Test
    void anUnreachableAasServerIsLoggedAndDoesNotFailTheOperation() {
        knownProvenance();
        doThrow(mock(RetryableException.class)).when(aasRepository).upsertShell(any());

        assertThatCode(() -> handler.ensureAas(instanceId)).doesNotThrowAnyException();
    }

    @Test
    void deleteAasToleratesWhatIsGoneAlready() {
        doThrow(mock(NotFoundException.class)).when(submodelRegistry).deleteSubmodelDescriptor(anyString());
        doThrow(mock(NotFoundException.class)).when(aasRepository).deleteShell(anyString());

        assertThatCode(() -> handler.deleteAas(instanceId)).doesNotThrowAnyException();
        verify(submodelRegistry, times(2)).deleteSubmodelDescriptor(anyString());
    }

    @Test
    void backfillGivesExistingInstancesProvenanceAndAas() throws Exception {
        var instance = new ServiceInstance(instanceId, List.of(), Map.of(), resourceId, UUID.randomUUID(),
                UUID.randomUUID(), versionId, List.of(), List.of());
        when(persistence.getAllUnfiltered()).thenReturn(List.of(instance));
        when(persistence.getOwnerGroups(instanceId)).thenReturn(java.util.Set.of("/users/a"));
        when(provenance.find(instanceId)).thenReturn(Optional.empty());

        handler.init();
        verify(provenance, timeout(5000)).record(eq(instanceId), eq(resourceId), eq(versionId), eq("DEPLOYED"), any());
    }

    @Test
    void aFailingBackfillDoesNotBreakTheStartup() throws Exception {
        when(persistence.getAllUnfiltered()).thenThrow(new IllegalStateException("db down"));
        assertThatCode(handler::init).doesNotThrowAnyException();
        verify(persistence, timeout(5000)).getAllUnfiltered();
    }
    @Test
    void oneBrokenInstanceDoesNotKeepTheOthersFromTheBackfill() {
        var broken = new ServiceInstance(UUID.randomUUID(), List.of(), Map.of(), resourceId, UUID.randomUUID(),
                UUID.randomUUID(), versionId, List.of(), List.of());
        var good = new ServiceInstance(instanceId, List.of(), Map.of(), resourceId, UUID.randomUUID(),
                UUID.randomUUID(), versionId, List.of(), List.of());
        when(persistence.getAllUnfiltered()).thenReturn(List.of(broken, good));
        when(persistence.getOwnerGroups(broken.getId())).thenThrow(new NullPointerException("group_ids is null"));
        when(persistence.getOwnerGroups(instanceId)).thenReturn(java.util.Set.of("/users/a"));
        when(provenance.find(any())).thenReturn(Optional.empty());

        handler.init();

        verify(provenance, timeout(5000)).record(eq(instanceId), any(), any(), eq("DEPLOYED"), any());
    }
}
