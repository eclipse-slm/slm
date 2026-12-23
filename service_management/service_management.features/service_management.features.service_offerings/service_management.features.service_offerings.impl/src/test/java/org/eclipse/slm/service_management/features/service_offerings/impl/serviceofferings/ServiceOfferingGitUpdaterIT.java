package org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferings;

import org.eclipse.slm.service_management.features.service_offerings.api.servicecategories.ServiceOfferingCategory;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceOffering;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceOfferingCreateOrUpdateRequest;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceOfferingGitRepository;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersionDTOApi;
import org.eclipse.slm.service_management.features.service_offerings.impl.servicecategories.ServiceOfferingCategoryHandler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Imports the public example repository of a Git-based service offering
 * (https://github.com/eclipse-slm/slm-service-offering-example). It has the version tags 1.0.0 to 1.3.0 and the tags
 * non-version-tag and non-version-tag2, which do not match the default tag pattern and must be ignored.
 * Needs network access to github.com.
 */
public class ServiceOfferingGitUpdaterIT {

    private static final String REPO_URL = "https://github.com/eclipse-slm/slm-service-offering-example.git";

    @Test
    @SuppressWarnings("unchecked")
    public void initServiceOfferingFromGitRepo_createsOneVersionPerVersionTag(@TempDir Path cloneDirectory)
            throws Exception {
        var dashboard = new ServiceOfferingCategory("Dashboard");
        var categoryHandler = mock(ServiceOfferingCategoryHandler.class);
        when(categoryHandler.getServiceCategoriesByName("Dashboard")).thenReturn(List.of(dashboard));
        when(categoryHandler.getServiceCategories()).thenReturn(List.of(dashboard));

        var updater = new ServiceOfferingGitUpdater(60, cloneDirectory.toString(), categoryHandler,
                mock(ServiceOfferingGitRepositoryJpaRepository.class));
        var listener = mock(ServiceOfferingGitUpdaterListener.class);
        var serviceOffering = new ServiceOffering(UUID.randomUUID());
        var requestCaptor = ArgumentCaptor.forClass(ServiceOfferingCreateOrUpdateRequest.class);
        ArgumentCaptor<List<ServiceOfferingVersionDTOApi>> versionsCaptor = ArgumentCaptor.forClass(List.class);
        when(listener.onNewServiceOfferingVersionsDetected(any(), requestCaptor.capture(), versionsCaptor.capture()))
                .thenReturn(serviceOffering);
        updater.setServiceOfferingGitUpdaterListener(listener);

        var gitRepository = new ServiceOfferingGitRepository(UUID.randomUUID(), REPO_URL);
        gitRepository.setServiceVendorId(UUID.randomUUID());
        var result = updater.initServiceOfferingFromGitRepo(gitRepository);
        try {
            verify(listener, times(1)).onNewServiceOfferingVersionsDetected(any(), any(), any());

            var versions = versionsCaptor.getValue().stream()
                    .map(ServiceOfferingVersionDTOApi::getVersion)
                    .sorted()
                    .toList();
            assertEquals(List.of("1.0.0", "1.1.0", "1.2.0", "1.3.0"), versions);
            versionsCaptor.getValue().forEach(version -> {
                assertNotNull(version.getId());
                assertNotNull(version.getCreated());
            });

            var request = requestCaptor.getValue();
            assertEquals("Grafana", request.getName());
            assertSame(gitRepository, request.getGitRepository());
            assertSame(serviceOffering, result.getServiceOffering());
        } finally {
            updater.removeServiceOfferingGitRepository(result);
        }
    }
}
