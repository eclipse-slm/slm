package org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions;

import org.eclipse.slm.common.minio.client.MinioClient;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersion;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersionUsage;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceOffering;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.docker.container.DockerContainerDeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.filearchive.FileArchiveDeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferings.ServiceOfferingHandler;
import org.eclipse.slm.service_management.features.service_offerings.impl.bom.BillOfMaterialsSummaryCache;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferings.ServiceOfferingGitRepositoryJpaRepository;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferings.ServiceOfferingGitUpdater;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferings.ServiceOfferingJpaRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** A version that is in use is immutable: change, requirements change and delete are refused, the same content is accepted. */
class ServiceOfferingVersionHandlerLockTest {

    private ServiceOfferingVersionHandler handler;
    private ServiceOfferingVersionJpaRepository versionRepository;
    private ServiceOffering offering;
    private ServiceOfferingVersion saved;
    private boolean inUse;

    @BeforeEach
    void setUp() throws Exception {
        versionRepository = mock(ServiceOfferingVersionJpaRepository.class);
        var offeringHandler = mock(ServiceOfferingHandler.class);
        handler = new ServiceOfferingVersionHandler(versionRepository, offeringHandler,
                mock(ServiceOfferingGitUpdater.class), mock(ServiceOfferingGitRepositoryJpaRepository.class),
                mock(ApplicationEventPublisher.class), mock(MinioClient.class),
                mock(ServiceOfferingVersionBillOfMaterialsJpaRepository.class), mock(ServiceOfferingJpaRepository.class),
                mock(BillOfMaterialsSummaryCache.class), "5MB");
        ServiceOfferingVersionUsage usage = id -> inUse;
        ReflectionTestUtils.setField(handler, "versionUsages", List.of(usage));

        offering = new ServiceOffering(UUID.randomUUID());
        saved = new ServiceOfferingVersion(UUID.randomUUID(), offering, "1.0.0", new DockerContainerDeploymentDefinition());
        offering.getVersions().add(saved);
        when(offeringHandler.getServiceOfferingById(offering.getId())).thenReturn(offering);
        when(versionRepository.findById(saved.getId())).thenReturn(Optional.of(saved));
        when(versionRepository.save(any())).thenAnswer(i -> i.getArgument(0));
    }

    private ServiceOfferingVersion update(String version) {
        return new ServiceOfferingVersion(saved.getId(), offering, version, new DockerContainerDeploymentDefinition());
    }

    @Test
    void versionNotInUseCanBeChanged() throws Exception {
        inUse = false;

        handler.createOrUpdateServiceOfferingVersionWithId(update("1.1.0"));

        assertThat(saved.getVersion()).isEqualTo("1.1.0");
    }

    @Test
    void versionInUseRefusesAChangeButAcceptsTheSameContent() throws Exception {
        inUse = true;

        assertThatThrownBy(() -> handler.createOrUpdateServiceOfferingVersionWithId(update("1.1.0")))
                .isInstanceOf(ServiceOfferingVersionLockedException.class);
        assertThat(saved.getVersion()).isEqualTo("1.0.0");
        verify(versionRepository, never()).save(any());

        handler.createOrUpdateServiceOfferingVersionWithId(update("1.0.0"));
        assertThat(saved.getVersion()).isEqualTo("1.0.0");
    }

    @Test
    void versionInUseCannotBeDeleted() {
        inUse = true;

        assertThatThrownBy(() -> handler.deleteServiceOfferingVersionById(offering.getId(), saved.getId()))
                .isInstanceOf(ServiceOfferingVersionLockedException.class);
        verify(versionRepository, never()).deleteById(any());
    }

    @Test
    void versionNotInUseCanBeDeleted() throws Exception {
        inUse = false;

        handler.deleteServiceOfferingVersionById(offering.getId(), saved.getId());

        verify(versionRepository).deleteById(saved.getId());
    }

    @Test
    void requirementsOfAVersionInUseCannotChange() {
        inUse = true;
        var requirements = List.of(new org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceRequirement());

        assertThatThrownBy(() -> handler.updateServiceRequirements(offering.getId(), saved.getId(), requirements))
                .isInstanceOf(ServiceOfferingVersionLockedException.class);
    }

    @Test
    void newVersionIgnoresUploadedFileFieldsOfTheRequest() throws Exception {
        var archive = new FileArchiveDeploymentDefinition();
        archive.setArchivePath("other/object/in/the/bucket");
        archive.setSha256("deadbeef");
        archive.setArchiveType("zip");
        var created = new ServiceOfferingVersion(UUID.randomUUID(), offering, "2.0.0", archive);
        when(versionRepository.findById(created.getId())).thenReturn(Optional.empty());

        handler.createOrUpdateServiceOfferingVersionWithId(created);

        assertThat(archive.getArchivePath()).isEmpty();
        assertThat(archive.getSha256()).isEmpty();
        assertThat(archive.getArchiveType()).isEmpty();
    }
}
