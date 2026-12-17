package org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions;

import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceOfferingCreateOrUpdateRequest;
import static org.mockito.Mockito.when;
import org.eclipse.slm.common.minio.client.MinioClient;
import org.eclipse.slm.common.utils.objectmapper.ObjectMapperUtils;
import org.eclipse.slm.service_management.features.service_offerings.api.servicecategories.ServiceOfferingCategory;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.DeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceOffering;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceOfferingDTOApi;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.codesys.CodesysDeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.docker.container.DockerContainerDeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersionDTOApi;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersionDTOShort;
import org.eclipse.slm.service_management.features.service_offerings.api.servicevendors.ServiceVendor;
import org.eclipse.slm.service_management.features.service_offerings.impl.DTOConfig;
import org.eclipse.slm.service_management.features.service_offerings.impl.bom.BillOfMaterialsSummaryCache;
import org.eclipse.slm.service_management.features.service_offerings.impl.servicecategories.ServiceCategoryJpaRepository;
import org.eclipse.slm.service_management.features.service_offerings.impl.servicecategories.ServiceOfferingCategoryHandler;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferings.ServiceOfferingGitUpdater;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferings.ServiceOfferingHandler;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferings.ServiceOfferingJpaRepository;
import org.eclipse.slm.service_management.features.service_offerings.impl.servicevendors.ServiceVendorHandler;
import org.eclipse.slm.service_management.features.service_offerings.impl.servicevendors.ServiceVendorJpaRepository;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Service offering versions through {@link ServiceOfferingVersionHandler} the way requests run with
 * {@code spring.jpa.open-in-view=false}: no transaction and no persistence context around the handler calls, every
 * repository call gets its own, entities are detached in between. The lazy {@code ServiceOffering.versions} are
 * loaded outside a transaction via {@code hibernate.enable_lazy_load_no_trans}.
 */
@DataJpaTest
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@ContextConfiguration(classes = { ServiceOfferingVersionHandlerWithoutOpenInViewIT.TestConfig.class })
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
public class ServiceOfferingVersionHandlerWithoutOpenInViewIT {

    @Configuration
    @EntityScan(basePackages = {
            "org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions",
            "org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings",
            "org.eclipse.slm.service_management.features.service_offerings.api.servicecategories",
            "org.eclipse.slm.service_management.features.service_offerings.api.servicevendors"
    })
    @EnableJpaRepositories(basePackageClasses = {
            ServiceOfferingVersionJpaRepository.class,
            ServiceOfferingJpaRepository.class,
            ServiceCategoryJpaRepository.class,
            ServiceVendorJpaRepository.class
    })
    @Import({ ServiceOfferingVersionHandler.class, ServiceOfferingHandler.class, BillOfMaterialsSummaryCache.class })
    static class TestConfig {
    }

    @MockitoBean
    private ServiceVendorHandler serviceVendorHandler;

    @MockitoBean
    private ServiceOfferingCategoryHandler serviceOfferingCategoryHandler;

    @MockitoBean
    private ServiceOfferingGitUpdater serviceOfferingGitUpdater;

    @MockitoBean
    private MinioClient minioClient;

    @Autowired
    private ServiceOfferingVersionHandler serviceOfferingVersionHandler;

    @Autowired
    private ServiceOfferingHandler serviceOfferingHandler;

    @Autowired
    private ServiceOfferingVersionJpaRepository serviceOfferingVersionJpaRepository;

    @Autowired
    private ServiceOfferingJpaRepository serviceOfferingJpaRepository;

    @Autowired
    private ServiceCategoryJpaRepository serviceCategoryJpaRepository;

    @Autowired
    private ServiceVendorJpaRepository serviceVendorJpaRepository;

    private UUID serviceOfferingId;

    private long serviceCategoryCountBefore;

    @BeforeAll
    public static void configureModelMapper() {
        // Done by the application on startup
        DTOConfig.configureModelMapper();
    }

    @BeforeEach
    public void init() {
        var serviceCategory = serviceCategoryJpaRepository.save(new ServiceOfferingCategory(UUID.randomUUID().toString()));
        var serviceVendor = serviceVendorJpaRepository.save(new ServiceVendor(UUID.randomUUID()));
        var serviceOffering = new ServiceOffering(UUID.randomUUID());
        serviceOffering.setServiceCategory(serviceCategory);
        serviceOffering.setServiceVendor(serviceVendor);
        this.serviceOfferingId = serviceOfferingJpaRepository.save(serviceOffering).getId();
        this.serviceCategoryCountBefore = serviceCategoryJpaRepository.count();
    }

    @Test
    @DisplayName("Service offering with its versions maps to the DTO outside a transaction")
    public void serviceOfferingWithVersionsMapsToDto() throws Exception {
        var versionId1 = this.createVersion("1.0.0", this.dockerContainer());
        var versionId2 = this.createVersion("1.0.1", this.dockerContainer());

        // Like ServiceOfferingRestController: load in the handler, map in the controller
        var serviceOffering = this.serviceOfferingHandler.getServiceOfferingById(this.serviceOfferingId);
        var dto = ObjectMapperUtils.map(serviceOffering, ServiceOfferingDTOApi.class);
        var dtos = ObjectMapperUtils.mapAll(this.serviceOfferingHandler.getServiceOfferings(null), ServiceOfferingDTOApi.class);

        assertThat(dto.getVersions()).extracting(ServiceOfferingVersionDTOShort::getId)
                .containsExactlyInAnyOrder(versionId1, versionId2);
        assertThat(dtos).filteredOn(d -> this.serviceOfferingId.equals(d.getId())).singleElement()
                .satisfies(d -> assertThat(d.getVersions()).hasSize(2));
    }

    @Test
    @DisplayName("Update of an existing version outside a transaction")
    public void updateVersion() throws Exception {
        var versionId = this.createVersion("1.0.0", this.dockerContainer());

        var update = this.dto(versionId, "1.0.1", this.dockerContainer());
        this.serviceOfferingVersionHandler.createOrUpdateServiceOfferingVersionWithId(update);

        assertThat(this.serviceOfferingVersionJpaRepository.findById(versionId).orElseThrow().getVersion()).isEqualTo("1.0.1");
        assertThat(this.serviceOfferingVersionJpaRepository.findByServiceOfferingId(this.serviceOfferingId)).hasSize(1);
    }

    @Test
    @DisplayName("Upload of a CODESYS application sets the path and keeps a single version")
    public void uploadCodesysApplication() throws Exception {
        var deploymentDefinition = new CodesysDeploymentDefinition();
        deploymentDefinition.setApplicationPath("");
        var versionId = this.createVersion("1.0.0", deploymentDefinition);

        var file = new MockMultipartFile("file", "application.zip", "application/zip", new byte[] { 1, 2, 3 });
        this.serviceOfferingVersionHandler.createOrUpdateServiceOfferingFile(this.serviceOfferingId, versionId, file);

        var saved = this.serviceOfferingVersionJpaRepository.findById(versionId).orElseThrow();
        assertThat(((CodesysDeploymentDefinition) saved.getDeploymentDefinition()).getApplicationPath())
                .isEqualTo("/service-offering/" + this.serviceOfferingId + "/version/" + versionId + "/application.zip");
        assertThat(this.serviceOfferingVersionJpaRepository.findByServiceOfferingId(this.serviceOfferingId))
                .singleElement().satisfies(v -> assertThat(v.getId()).isEqualTo(versionId));
    }

    @Test
    @DisplayName("Delete of a version outside a transaction")
    public void deleteVersion() throws Exception {
        var versionId1 = this.createVersion("1.0.0", this.dockerContainer());
        var versionId2 = this.createVersion("1.0.1", this.dockerContainer());

        this.serviceOfferingVersionHandler.deleteServiceOfferingVersionById(this.serviceOfferingId, versionId1);

        assertThat(this.serviceOfferingVersionJpaRepository.findById(versionId1)).isEmpty();
        var serviceOffering = this.serviceOfferingHandler.getServiceOfferingById(this.serviceOfferingId);
        assertThat(ObjectMapperUtils.map(serviceOffering, ServiceOfferingDTOApi.class).getVersions())
                .extracting(ServiceOfferingVersionDTOShort::getId).containsExactly(versionId2);
    }

    @Test
    @DisplayName("Create and update of a service offering with an existing category and vendor outside a transaction")
    public void createAndUpdateServiceOffering() throws Exception {
        // Like the real handlers: category and vendor are loaded in their own transaction, so they are detached
        var serviceCategory = serviceCategoryJpaRepository.save(new ServiceOfferingCategory(UUID.randomUUID().toString()));
        var serviceVendor = serviceVendorJpaRepository.save(new ServiceVendor(UUID.randomUUID()));
        when(this.serviceOfferingCategoryHandler.getServiceCategoryById(serviceCategory.getId()))
                .thenAnswer(i -> serviceCategoryJpaRepository.findById(serviceCategory.getId()).orElseThrow());
        when(this.serviceVendorHandler.getServiceVendorById(serviceVendor.getId()))
                .thenAnswer(i -> serviceVendorJpaRepository.findById(serviceVendor.getId()).orElseThrow());

        var request = new ServiceOfferingCreateOrUpdateRequest("name", "description", "short description",
                serviceCategory.getId(), serviceVendor.getId());
        request.setId(UUID.randomUUID());
        this.serviceOfferingHandler.createOrUpdateServiceOfferingWithId(request);
        request.setName("new name");
        this.serviceOfferingHandler.createOrUpdateServiceOfferingWithId(request);

        var saved = this.serviceOfferingJpaRepository.findById(request.getId()).orElseThrow();
        assertThat(saved.getName()).isEqualTo("new name");
        assertThat(saved.getServiceCategory().getId()).isEqualTo(serviceCategory.getId());
        assertThat(saved.getServiceVendor().getId()).isEqualTo(serviceVendor.getId());
        assertThat(this.serviceCategoryJpaRepository.count()).isEqualTo(this.serviceCategoryCountBefore + 1);
    }

    private UUID createVersion(String version, DeploymentDefinition deploymentDefinition) throws Exception {
        return this.serviceOfferingVersionHandler
                .createServiceOfferingVersionWithAutoGeneratedId(this.dto(null, version, deploymentDefinition)).getId();
    }

    private ServiceOfferingVersionDTOApi dto(UUID id, String version, DeploymentDefinition deploymentDefinition) {
        var dto = new ServiceOfferingVersionDTOApi();
        dto.setId(id);
        dto.setServiceOfferingId(this.serviceOfferingId);
        dto.setVersion(version);
        dto.setDeploymentDefinition(deploymentDefinition);
        return dto;
    }

    private DockerContainerDeploymentDefinition dockerContainer() {
        var deploymentDefinition = new DockerContainerDeploymentDefinition();
        deploymentDefinition.setImageRepository("nginx");
        deploymentDefinition.setImageTag("latest");
        return deploymentDefinition;
    }
}
