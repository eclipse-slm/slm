package org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions;

import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.dependencies.ServiceOfferingVersionDependency;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.dependencies.ServiceOfferingVersionDependencyScope;
import java.util.List;
import org.eclipse.slm.service_management.features.service_offerings.api.servicecategories.ServiceOfferingCategory;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceOffering;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersion;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersionBillOfMaterials;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.docker.compose.DockerComposeDeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.docker.container.DockerContainerDeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.docker.container.DockerRestartPolicy;
import org.eclipse.slm.service_management.features.service_offerings.api.servicevendors.ServiceVendor;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.TestInstance.Lifecycle.PER_CLASS;

@DataJpaTest
@ContextConfiguration(classes = { ServiceOfferingVersionJpaRepositoryTestConfig.class })
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
public class ServiceOfferingVersionJpaRepositoryIT {

    @Autowired
    protected ServiceOfferingVersionJpaRepository serviceOfferingVersionJpaRepository;

    @Autowired
    protected ServiceOfferingVersionBillOfMaterialsJpaRepository billOfMaterialsJpaRepository;

    @Autowired
    private TestEntityManager entityManager;

    protected ServiceOfferingCategory sampleServiceCategory = new ServiceOfferingCategory(UUID.randomUUID().toString());

    protected ServiceVendor sampleServiceVendor = new ServiceVendor(UUID.randomUUID());

    protected ServiceOffering sampleServiceOffering1 = new ServiceOffering(UUID.randomUUID());

    protected ServiceOffering sampleServiceOffering2 = new ServiceOffering(UUID.randomUUID());

    @BeforeEach
    public void init() {
        // Fresh entities per test: nested PER_CLASS tests reuse this instance, and merging a detached
        // entity whose row was rolled back fails with an OptimisticLockException (Hibernate 6.6+)
        sampleServiceCategory = new ServiceOfferingCategory(UUID.randomUUID().toString());
        sampleServiceVendor = new ServiceVendor(UUID.randomUUID());
        sampleServiceOffering1 = new ServiceOffering(UUID.randomUUID());
        sampleServiceOffering2 = new ServiceOffering(UUID.randomUUID());
        sampleServiceCategory = entityManager.merge(sampleServiceCategory);
        sampleServiceVendor = entityManager.merge(sampleServiceVendor);

        sampleServiceOffering1.setServiceCategory(sampleServiceCategory);
        sampleServiceOffering1.setServiceVendor(sampleServiceVendor);
        sampleServiceOffering1 = entityManager.merge(sampleServiceOffering1);

        sampleServiceOffering2.setServiceCategory(sampleServiceCategory);
        sampleServiceOffering2.setServiceVendor(sampleServiceVendor);
        sampleServiceOffering2 = entityManager.merge(sampleServiceOffering2);
    }

    @Nested
    @TestInstance(PER_CLASS)
    public class find {
        @DisplayName("Find all service offering versions")
        @Test
        public void findAllServiceOfferingVersions() {
            var deploymentDefinition = new DockerContainerDeploymentDefinition();
            var testServiceOfferingVersion1 = new ServiceOfferingVersion(
                    UUID.randomUUID(), sampleServiceOffering1, "1.0.0", deploymentDefinition);
            var testServiceOfferingVersion2 = new ServiceOfferingVersion(
                    UUID.randomUUID(), sampleServiceOffering2, "1.0.1", deploymentDefinition);
            testServiceOfferingVersion1 = entityManager.persist(testServiceOfferingVersion1);
            testServiceOfferingVersion2 = entityManager.persist(testServiceOfferingVersion2);

            var serviceOfferingVersions = serviceOfferingVersionJpaRepository.findAll();

            assertThat(serviceOfferingVersions).hasSize(2)
                    .usingRecursiveFieldByFieldElementComparator()
                    .contains(testServiceOfferingVersion1)
                    .contains(testServiceOfferingVersion2);
        }

        @DisplayName("Dependencies are stored with the version, the bill of materials in its own table")
        @Test
        public void dependenciesAndBillOfMaterialsAreStored() {
            var serviceOfferingVersionId = UUID.randomUUID();
            var testServiceOfferingVersion = new ServiceOfferingVersion(
                    serviceOfferingVersionId, sampleServiceOffering1, "1.0.0", new DockerContainerDeploymentDefinition());
            var dependency = new ServiceOfferingVersionDependency(sampleServiceOffering2.getId(), ">=1.2.0 <2.0.0",
                    ServiceOfferingVersionDependencyScope.SAME_RESOURCE);
            testServiceOfferingVersion.setDependencies(List.of(dependency));
            entityManager.persist(testServiceOfferingVersion);
            var bom = "{\"bomFormat\":\"CycloneDX\",\"specVersion\":\"1.6\",\"components\":[]}";
            entityManager.persist(new ServiceOfferingVersionBillOfMaterials(serviceOfferingVersionId, bom));
            entityManager.flush();
            entityManager.clear();

            var loaded = serviceOfferingVersionJpaRepository.findById(serviceOfferingVersionId).orElseThrow();
            assertThat(loaded.getDependencies()).singleElement().satisfies(d -> {
                assertThat(d.getServiceOfferingId()).isEqualTo(sampleServiceOffering2.getId());
                assertThat(d.getVersionRange()).isEqualTo(">=1.2.0 <2.0.0");
                assertThat(d.getScope()).isEqualTo(ServiceOfferingVersionDependencyScope.SAME_RESOURCE);
            });
            assertThat(billOfMaterialsJpaRepository.findContentByServiceOfferingVersionId(serviceOfferingVersionId)).contains(bom);
            assertThat(billOfMaterialsJpaRepository.findServiceOfferingVersionIdsIn(List.of(serviceOfferingVersionId, UUID.randomUUID())))
                    .containsExactly(serviceOfferingVersionId);
        }

        @DisplayName("The bill of materials is deleted with its version (ON DELETE CASCADE)")
        @Test
        public void billOfMaterialsIsDeletedWithItsVersion() {
            var serviceOfferingVersionId = UUID.randomUUID();
            entityManager.persist(new ServiceOfferingVersion(
                    serviceOfferingVersionId, sampleServiceOffering1, "1.0.0", new DockerContainerDeploymentDefinition()));
            entityManager.persist(new ServiceOfferingVersionBillOfMaterials(serviceOfferingVersionId,
                    "{\"bomFormat\":\"CycloneDX\",\"specVersion\":\"1.6\"}"));
            entityManager.flush();
            entityManager.clear();

            serviceOfferingVersionJpaRepository.deleteById(serviceOfferingVersionId);
            entityManager.flush();
            entityManager.clear();

            assertThat(billOfMaterialsJpaRepository.existsById(serviceOfferingVersionId)).isFalse();
        }

        @DisplayName("Find service offering version by id")
        @Test
        public void findServiceOfferingVersionById() {
            var serviceOfferingVersionId = UUID.randomUUID();
            var deploymentDefinition = new DockerContainerDeploymentDefinition();
            var testServiceOfferingVersion = new ServiceOfferingVersion(
                    serviceOfferingVersionId, sampleServiceOffering1, "1.0.0", deploymentDefinition);
            testServiceOfferingVersion = entityManager.persist(testServiceOfferingVersion);

            var serviceOfferingVersionOptional = serviceOfferingVersionJpaRepository.findById(serviceOfferingVersionId);
            assertThat(serviceOfferingVersionOptional).isPresent();
        }

        @DisplayName("Find service offering versions for service offering")
        @Test
        public void findServiceOfferingVersionsForServiceOffering() {
            var deploymentDefinition = new DockerContainerDeploymentDefinition();
            var testServiceOfferingVersion11 = new ServiceOfferingVersion(
                    UUID.randomUUID(), sampleServiceOffering1, "1.0.0", deploymentDefinition);
            var testServiceOfferingVersion12 = new ServiceOfferingVersion(
                    UUID.randomUUID(), sampleServiceOffering1, "1.0.1", deploymentDefinition);
            var testServiceOfferingVersion2 = new ServiceOfferingVersion(
                    UUID.randomUUID(), sampleServiceOffering2, "2.0.0", deploymentDefinition);
            testServiceOfferingVersion11 = entityManager.persist(testServiceOfferingVersion11);
            testServiceOfferingVersion12 = entityManager.persist(testServiceOfferingVersion12);
            testServiceOfferingVersion2 = entityManager.persist(testServiceOfferingVersion2);

            var serviceOfferingVersions = serviceOfferingVersionJpaRepository
                    .findByServiceOfferingId(sampleServiceOffering1.getId());

            assertThat(serviceOfferingVersions).hasSize(2)
                    .usingRecursiveFieldByFieldElementComparator()
                    .contains(testServiceOfferingVersion11)
                    .contains(testServiceOfferingVersion12);
        }
    }

    @Nested
    @TestInstance(PER_CLASS)
    public class save {

        @Test
        @DisplayName("Save service offering version with missing deployment definition and missing service offering")
        public void saveWithMissingDeploymentDefinitionAndServiceOffering() {
            var testServiceOfferingVersion = new ServiceOfferingVersion(
                    UUID.randomUUID(), null, "1.0.0", null);

            Exception exception = assertThrows(DataIntegrityViolationException.class, () -> {
                serviceOfferingVersionJpaRepository.saveAndFlush(testServiceOfferingVersion);
            });

            assertThat(exception.getMessage())
                    .contains("cannot be null");
        }

        @Test
        @DisplayName("Save service offering version with missing deployment definition")
        public void saveWithMissingDeploymentDefinition() {
            var testServiceOfferingVersion = new ServiceOfferingVersion(
                    UUID.randomUUID(), sampleServiceOffering1, "1.0.0", null);

            Exception exception = assertThrows(DataIntegrityViolationException.class, () -> {
                serviceOfferingVersionJpaRepository.saveAndFlush(testServiceOfferingVersion);
            });

            assertThat(exception.getMessage())
                    .contains("cannot be null")
                    .contains("deployment_definition");
        }

        @Test
        @DisplayName("Save service offering version with missing service offering")
        public void saveWithMissingServiceOffering() {
            var deploymentDefinition = new DockerContainerDeploymentDefinition();
            var testServiceOfferingVersion = new ServiceOfferingVersion(
                    UUID.randomUUID(), null, "1.0.0", deploymentDefinition);

            Exception exception = assertThrows(DataIntegrityViolationException.class, () -> {
                serviceOfferingVersionJpaRepository.saveAndFlush(testServiceOfferingVersion);
            });

            assertThat(exception.getMessage())
                    .contains("cannot be null")
                    .contains("service_offering_id");
        }

        @Test
        @DisplayName("Save service offering without id")
        public void saveServiceOfferingWithoutId() {
            var deploymentDefinition = new DockerContainerDeploymentDefinition();
            var version = UUID.randomUUID().toString();
            var testServiceOfferingVersion = new ServiceOfferingVersion(
                    null, sampleServiceOffering1, version, deploymentDefinition);

            serviceOfferingVersionJpaRepository.save(testServiceOfferingVersion);

            var savedServiceOfferings = serviceOfferingVersionJpaRepository.findAll();

            var optionalFoundOffering = savedServiceOfferings.stream()
                    .filter(serviceOffering -> testServiceOfferingVersion.getVersion().equals(version)).findAny();

            assertThat(optionalFoundOffering).isPresent();
        }

        @Test
        @DisplayName("Save service offering with id")
        public void saveServiceOfferingWithId() {
            var deploymentDefinition = new DockerContainerDeploymentDefinition();
            var serviceOfferingVersionId = UUID.randomUUID();
            var testServiceOfferingVersion = new ServiceOfferingVersion(
                    serviceOfferingVersionId, sampleServiceOffering1, "1.0.0", deploymentDefinition);

            testServiceOfferingVersion = serviceOfferingVersionJpaRepository.save(testServiceOfferingVersion);

            var serviceOfferingVersion = entityManager.find(ServiceOfferingVersion.class, serviceOfferingVersionId);
            assertThat(serviceOfferingVersion).isNotNull();
        }
    }

    @Nested
    @TestInstance(PER_CLASS)
    public class update
    {
        @Test
        @DisplayName("Update existing service offering version")
        public void updateExistingServiceOfferingVersion()
        {
            var deploymentDefinition = new DockerContainerDeploymentDefinition();
            var version = UUID.randomUUID().toString();
            var serviceOfferingVersionId = UUID.randomUUID();
            var testServiceOfferingVersion = new ServiceOfferingVersion(
                    serviceOfferingVersionId, sampleServiceOffering1, version, deploymentDefinition);
            testServiceOfferingVersion = entityManager.persist(testServiceOfferingVersion);
            var savedServiceOfferingVersion = entityManager.find(ServiceOfferingVersion.class, serviceOfferingVersionId);
            assertThat(savedServiceOfferingVersion).isNotNull();

            var newVersion = UUID.randomUUID().toString();
            testServiceOfferingVersion.setVersion(newVersion);
            serviceOfferingVersionJpaRepository.save(testServiceOfferingVersion);

            savedServiceOfferingVersion = entityManager.find(ServiceOfferingVersion.class, serviceOfferingVersionId);
            assertThat(savedServiceOfferingVersion).isNotNull();
            assertThat(savedServiceOfferingVersion.getVersion()).isEqualTo(newVersion);
        }
    }

    @Nested
    @TestInstance(PER_CLASS)
    public class deploymentDefinitions {
        @Test
        @DisplayName("Read deployment definition - Docker Container")
        public void readDeploymentDefinitionDockerContainer() {
            var deploymentDefinition = new DockerContainerDeploymentDefinition();
            deploymentDefinition.setImageRepository("myImage");
            deploymentDefinition.setImageTag("v1");
            deploymentDefinition.setRestartPolicy(DockerRestartPolicy.ON_FAILURE);
            var serviceOfferingVersionId = UUID.randomUUID();
            var testServiceOfferingVersion = new ServiceOfferingVersion(
                    serviceOfferingVersionId, sampleServiceOffering1, "1.0.0", deploymentDefinition);
            testServiceOfferingVersion = entityManager.persist(testServiceOfferingVersion);

            var optionalServiceOfferingVersion = serviceOfferingVersionJpaRepository.findById(serviceOfferingVersionId);

            assertThat(optionalServiceOfferingVersion).isPresent();
            assertThat(optionalServiceOfferingVersion.get().getDeploymentDefinition())
                    .usingRecursiveComparison().isEqualTo(deploymentDefinition);
        }

        @Test
        @DisplayName("Read deployment definition - Docker Compose")
        public void readDeploymentDefinitionDockerCompose() {
            var deploymentDefinition = new DockerComposeDeploymentDefinition();
            deploymentDefinition.setComposeFile("asdasdasd");
            deploymentDefinition.setDotEnvFile("sdfgdsfgdsgdsg");
            deploymentDefinition.setEnvFiles(Map.of("env.list", "asdasd=asdasd"));
            var serviceOfferingVersionId = UUID.randomUUID();
            var testServiceOfferingVersion = new ServiceOfferingVersion(
                    serviceOfferingVersionId, sampleServiceOffering1, "1.0.0", deploymentDefinition);
            testServiceOfferingVersion = entityManager.persist(testServiceOfferingVersion);

            var optionalServiceOfferingVersion = serviceOfferingVersionJpaRepository.findById(serviceOfferingVersionId);

            assertThat(optionalServiceOfferingVersion).isPresent();
            assertThat(optionalServiceOfferingVersion.get().getDeploymentDefinition())
                    .usingRecursiveComparison().isEqualTo(deploymentDefinition);
        }
    }
}
