package org.eclipse.slm.service_management.features.service_offerings.impl.aas;

import org.eclipse.digitaltwin.aas4j.v3.model.SubmodelDescriptor;
import org.eclipse.slm.aas.clients.shellrepository.AasRepositoryClient;
import org.eclipse.slm.aas.clients.shellrepository.AasRepositoryClientFactory;
import org.eclipse.slm.aas.clients.shellservice.AasServiceClient;
import org.eclipse.slm.aas.clients.submodelregistry.SubmodelRegistryClient;
import org.eclipse.slm.aas.clients.submodelregistry.SubmodelRegistryClientFactory;
import org.eclipse.slm.aas.server.core.endpoint.AasEndpoint;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceOffering;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersion;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersionEvent;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions.ServiceOfferingVersionAas;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions.ServiceOfferingVersionBillOfMaterialsJpaRepository;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions.ServiceOfferingVersionJpaRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BillOfMaterialsAasRegistrarTest {

    private final AasRepositoryClient aasRepositoryClient = mock(AasRepositoryClient.class);
    private final AasServiceClient shellClient = mock(AasServiceClient.class);
    private final SubmodelRegistryClient submodelRegistryClient = mock(SubmodelRegistryClient.class);
    private final ServiceOfferingVersionJpaRepository versionRepository = mock(ServiceOfferingVersionJpaRepository.class);
    private final ServiceOfferingVersionBillOfMaterialsJpaRepository bomRepository =
            mock(ServiceOfferingVersionBillOfMaterialsJpaRepository.class);
    private final AasEndpoint endpoint = mock(AasEndpoint.class);

    private BillOfMaterialsAasRegistrar registrar;
    private ServiceOfferingVersion version;
    private String submodelId;

    @BeforeEach
    void setUp() {
        var aasRepositoryClientFactory = mock(AasRepositoryClientFactory.class, RETURNS_DEEP_STUBS);
        when(aasRepositoryClientFactory.clientBuilder().apiVersion(any()).build()).thenReturn(aasRepositoryClient);
        var submodelRegistryClientFactory = mock(SubmodelRegistryClientFactory.class, RETURNS_DEEP_STUBS);
        when(submodelRegistryClientFactory.clientBuilder().apiVersion(any()).build()).thenReturn(submodelRegistryClient);
        when(endpoint.submodelUrl(any(), anyMap(), any())).thenReturn("https://slm.example/submodel");
        registrar = new BillOfMaterialsAasRegistrar(aasRepositoryClientFactory, submodelRegistryClientFactory,
                versionRepository, bomRepository, endpoint, "https://slm.example");

        var offering = new ServiceOffering();
        offering.setId(UUID.randomUUID());
        version = new ServiceOfferingVersion(UUID.randomUUID(), offering, "1.0.0", null);
        submodelId = BillOfMaterialsSubmodel.getSubmodelIdForServiceOfferingVersionId(version.getId());
        when(versionRepository.findById(version.getId())).thenReturn(Optional.of(version));
        when(aasRepositoryClient.shell(ServiceOfferingVersionAas.createAasIdFromServiceOfferingVersionId(version.getId())))
                .thenReturn(shellClient);
    }

    @Test
    void newShellGetsTheSubmodelOnlyIfTheVersionHasABom() {
        registrar.onShellCreated(version);
        verify(shellClient, never()).postSubmodelReference(any());
        verify(submodelRegistryClient, never()).upsertSubmodelDescriptor(any());

        when(bomRepository.existsById(version.getId())).thenReturn(true);
        registrar.onShellCreated(version);
        verify(shellClient).postSubmodelReference(any());
        var descriptor = ArgumentCaptor.forClass(SubmodelDescriptor.class);
        verify(submodelRegistryClient).upsertSubmodelDescriptor(descriptor.capture());
        assertThat(descriptor.getValue().getId()).isEqualTo(submodelId);
        assertThat(descriptor.getValue().getSemanticId().getKeys().get(0).getValue())
                .isEqualTo("https://eclipse.dev/slm/aas/sm/BillOfMaterials");
    }

    @Test
    void creationIsLeftToTheShellCallback() {
        when(bomRepository.existsById(version.getId())).thenReturn(true);

        registrar.onApplicationEvent(new ServiceOfferingVersionEvent(this, version.getId(), ServiceOfferingVersionEvent.Operation.CREATE));

        verify(shellClient, never()).postSubmodelReference(any());
    }

    @Test
    void removedBomRemovesReferenceAndDescriptor() {
        registrar.onApplicationEvent(new ServiceOfferingVersionEvent(this, version.getId(), ServiceOfferingVersionEvent.Operation.UPDATE));

        verify(shellClient).deleteSubmodelReference(submodelId);
        verify(submodelRegistryClient).deleteSubmodelDescriptor(submodelId);
    }

    @Test
    void deletedVersionRemovesTheDescriptor() {
        registrar.onApplicationEvent(new ServiceOfferingVersionEvent(this, version.getId(), ServiceOfferingVersionEvent.Operation.DELETE));

        verify(submodelRegistryClient).deleteSubmodelDescriptor(submodelId);
    }
}
