package org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferings;

import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.lib.PersonIdent;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceOffering;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceOfferingCreateOrUpdateRequest;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceOfferingGitRepository;
import org.eclipse.slm.service_management.features.service_offerings.api.servicecategories.ServiceOfferingCategory;
import org.eclipse.slm.service_management.features.service_offerings.api.servicevendors.ServiceVendor;
import org.eclipse.slm.service_management.features.service_offerings.impl.servicecategories.ServiceOfferingCategoryHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The vendor of an imported offering is the one the repository was added for, whatever its file says. */
class ServiceOfferingGitUpdaterVendorTest {

    private static final PersonIdent AUTHOR = new PersonIdent("test", "test@example.com");

    private final UUID vendorId = UUID.randomUUID();
    private final UUID foreignVendorId = UUID.randomUUID();
    private final ServiceOffering offering = new ServiceOffering(UUID.randomUUID());
    private final ArgumentCaptor<ServiceOfferingCreateOrUpdateRequest> request =
            ArgumentCaptor.forClass(ServiceOfferingCreateOrUpdateRequest.class);

    @TempDir
    private Path remote;

    @TempDir
    private Path clones;

    private ServiceOfferingGitUpdaterListener listener;
    private ServiceOfferingGitUpdater updater;

    @BeforeEach
    void setUp() throws Exception {
        var category = new ServiceOfferingCategory("Demo");
        var categoryHandler = mock(ServiceOfferingCategoryHandler.class);
        when(categoryHandler.getServiceCategoriesByName("Demo")).thenReturn(List.of(category));
        when(categoryHandler.getServiceCategories()).thenReturn(List.of(category));
        offering.setServiceVendor(new ServiceVendor(vendorId));
        listener = mock(ServiceOfferingGitUpdaterListener.class);
        when(listener.onNewServiceOfferingVersionsDetected(any(), request.capture(), any())).thenReturn(offering);
        updater = new ServiceOfferingGitUpdater(60, clones.toString(), categoryHandler,
                mock(ServiceOfferingGitRepositoryJpaRepository.class));
        updater.setServiceOfferingGitUpdaterListener(listener);
    }

    @Test
    void importAndLaterTagsKeepTheVendorTheRepositoryWasAddedFor() throws Exception {
        release("1.0.0", foreignVendorId);
        var repository = new ServiceOfferingGitRepository(UUID.randomUUID(), remote.toUri().toString());
        repository.setServiceVendorId(vendorId);

        repository = updater.initServiceOfferingFromGitRepo(repository);
        try {
            assertThat(request.getValue().getServiceVendorId()).isEqualTo(vendorId);

            release("1.1.0", foreignVendorId);
            // As after a restart: the vendor of the request is not stored with the repository
            repository.setServiceVendorId(null);
            updater.checkoutTagsAndCreateDTOs(List.of("1.1.0"), repository);

            verify(listener, times(2)).onNewServiceOfferingVersionsDetected(any(), any(), any());
            assertThat(request.getValue().getServiceVendorId()).isEqualTo(vendorId);
            assertThat(request.getValue().getId()).isEqualTo(offering.getId());
        } finally {
            updater.removeServiceOfferingGitRepository(repository);
        }
    }

    @Test
    void repositoryWithoutOfferingAndVendorIsIgnored() throws Exception {
        release("1.0.0", foreignVendorId);

        var repository = updater.initServiceOfferingFromGitRepo(
                new ServiceOfferingGitRepository(UUID.randomUUID(), remote.toUri().toString()));
        updater.removeServiceOfferingGitRepository(repository);

        verify(listener, never()).onNewServiceOfferingVersionsDetected(any(), any(), any());
    }

    private void release(String tag, UUID vendorInFile) throws Exception {
        Files.writeString(remote.resolve("cover.png"), "x");
        Files.writeString(remote.resolve("docker-compose.yml"), "services:\n  web:\n    image: nginx:1\n");
        Files.writeString(remote.resolve("fabos.yaml"), """
                name: Demo
                description: Demo
                shortDescription: Demo
                serviceCategoryName: Demo
                serviceVendorId: %s
                coverImageFilename: cover.png
                version:
                  version: "%s"
                  serviceOptionCategories: []
                  serviceRequirements: []
                  servicePorts: []
                  serviceRepositories: []
                  deploymentDefinition:
                    deploymentType: DOCKER_COMPOSE
                    composeFilename: docker-compose.yml
                """.formatted(vendorInFile, tag));
        try (var git = Git.init().setDirectory(remote.toFile()).call()) {
            git.add().addFilepattern(".").call();
            git.commit().setMessage(tag).setAuthor(AUTHOR).setCommitter(AUTHOR).setSign(false).call();
            git.tag().setName(tag).setAnnotated(false).call();
        }
    }
}
