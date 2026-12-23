package org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions;

import org.eclipse.slm.common.minio.client.MinioClient;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceOffering;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceOfferingCreateOrUpdateRequest;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceOfferingGitRepository;
import org.eclipse.slm.service_management.features.service_offerings.api.servicevendors.ServiceVendor;
import org.eclipse.slm.service_management.features.service_offerings.api.servicevendors.exceptions.ServiceVendorAccessDenied;
import org.eclipse.slm.service_management.features.service_offerings.impl.bom.BillOfMaterialsSummaryCache;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferings.ServiceOfferingGitRepositoryJpaRepository;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferings.ServiceOfferingGitUpdater;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferings.ServiceOfferingHandler;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferings.ServiceOfferingJpaRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The id in the file of a Git repository must not take over the offering of another vendor. */
class ServiceOfferingVersionHandlerImportVendorTest {

    private final UUID vendorId = UUID.randomUUID();
    private final ServiceOffering stored = new ServiceOffering(UUID.randomUUID());
    private ServiceOfferingHandler offeringHandler;
    private ServiceOfferingVersionHandler handler;

    @BeforeEach
    void setUp() throws Exception {
        offeringHandler = mock(ServiceOfferingHandler.class);
        handler = new ServiceOfferingVersionHandler(mock(ServiceOfferingVersionJpaRepository.class), offeringHandler,
                mock(ServiceOfferingGitUpdater.class), mock(ServiceOfferingGitRepositoryJpaRepository.class),
                mock(ApplicationEventPublisher.class), mock(MinioClient.class),
                mock(ServiceOfferingVersionBillOfMaterialsJpaRepository.class), mock(ServiceOfferingJpaRepository.class),
                mock(BillOfMaterialsSummaryCache.class), "5MB");
        stored.setServiceVendor(new ServiceVendor(vendorId));
        when(offeringHandler.getServiceOfferingById(stored.getId())).thenReturn(stored);
        when(offeringHandler.createOrUpdateServiceOfferingWithId(any())).thenReturn(stored);
    }

    private ServiceOfferingCreateOrUpdateRequest importFor(UUID vendor) {
        var request = new ServiceOfferingCreateOrUpdateRequest("a", "b", "c", 1, vendor);
        request.setId(stored.getId());
        request.setGitRepository(new ServiceOfferingGitRepository(UUID.randomUUID(), "https://git.example.com/a.git"));
        return request;
    }

    @Test
    void offeringOfAnotherVendorIsRefused() throws Exception {
        assertThatThrownBy(() -> handler.onNewServiceOfferingVersionsDetected(this, importFor(UUID.randomUUID()), List.of()))
                .isInstanceOf(ServiceVendorAccessDenied.class);
        verify(offeringHandler, never()).createOrUpdateServiceOfferingWithId(any());
    }

    @Test
    void offeringOfTheSameVendorIsUpdated() throws Exception {
        assertThat(handler.onNewServiceOfferingVersionsDetected(this, importFor(vendorId), List.of())).isSameAs(stored);
    }
}
