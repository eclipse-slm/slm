package org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions;

import org.eclipse.slm.service_management.features.service_deployment.api.deploymentdefinitions.dockercompose.InvalidDockerComposeFileException;
import org.eclipse.slm.common.minio.client.MinioClient;
import org.eclipse.slm.service_management.features.service_offerings.api.servicecategories.ServiceOfferingCategory;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.DeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceOffering;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceOfferingEnvironmentVariable;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.ServiceOfferingVersionCreateException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.ServiceOfferingVersionNotFoundException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceRequirement;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.codesys.CodesysDeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.docker.compose.DockerComposeDeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.docker.container.DockerContainerDeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.docker.container.DockerContainerPortMapping;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.docker.container.DockerRestartPolicy;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.kubernetes.KubernetesDeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOption;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionCategory;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionType;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionValueType;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersion;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersionDTOApi;
import org.eclipse.slm.service_management.features.service_offerings.api.servicevendors.ServiceVendor;
import org.eclipse.slm.service_management.features.service_offerings.impl.DTOConfig;
import org.eclipse.slm.service_management.features.service_offerings.impl.bom.BillOfMaterialsSummaryCache;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.BillOfMaterialsTooLargeException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.InvalidServiceOfferingVersionDependencyException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.dependencies.ServiceOfferingVersionDependency;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.dependencies.ServiceOfferingVersionDependencyScope;
import org.springframework.test.context.TestPropertySource;
import org.eclipse.slm.service_management.features.service_offerings.impl.servicecategories.ServiceOfferingCategoryHandler;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferings.ServiceOfferingGitUpdater;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferings.ServiceOfferingHandler;
import org.eclipse.slm.service_management.features.service_offerings.impl.servicevendors.ServiceVendorHandler;
import org.eclipse.slm.service_management.features.service_offerings.impl.servicevendors.ServiceVendorJpaRepository;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Create and update of service offering versions through {@link ServiceOfferingVersionHandler} against a real
 * database, the way the REST API (POST / PUT with the full {@link ServiceOfferingVersionDTOApi}) uses it.
 *
 * <p>The update runs in the same persistence context as the read of the existing version (like a web request with
 * open-session-in-view); the persistence context is flushed and cleared before reading back, so the assertions see
 * what was written to the database.
 */
@DataJpaTest
@ContextConfiguration(classes = { ServiceOfferingVersionHandlerIT.TestConfig.class })
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
@TestPropertySource(properties = "service-management.bill-of-materials.max-size=1KB")
public class ServiceOfferingVersionHandlerIT {

    @Configuration
    @EntityScan(basePackages = {
            "org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions",
            "org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings",
            "org.eclipse.slm.service_management.features.service_offerings.api.servicecategories",
            "org.eclipse.slm.service_management.features.service_offerings.api.servicevendors"
    })
    @EnableJpaRepositories(basePackages = {
            "org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions",
            "org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferings"
    })
    @Import({ ServiceOfferingVersionHandler.class, ServiceOfferingHandler.class, BillOfMaterialsSummaryCache.class })
    static class TestConfig {
    }

    @MockitoBean
    private ServiceVendorJpaRepository serviceVendorJpaRepository;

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
    private ServiceOfferingVersionJpaRepository serviceOfferingVersionJpaRepository;

    @Autowired
    private ServiceOfferingVersionBillOfMaterialsJpaRepository billOfMaterialsJpaRepository;

    @Autowired
    private TestEntityManager entityManager;

    private ServiceOffering serviceOffering;

    @BeforeAll
    public static void configureModelMapper() {
        // Done by the application on startup
        DTOConfig.configureModelMapper();
    }

    @BeforeEach
    public void init() {
        var serviceCategory = entityManager.merge(new ServiceOfferingCategory(UUID.randomUUID().toString()));
        var serviceVendor = entityManager.merge(new ServiceVendor(UUID.randomUUID()));
        var newServiceOffering = new ServiceOffering(UUID.randomUUID());
        newServiceOffering.setServiceCategory(serviceCategory);
        newServiceOffering.setServiceVendor(serviceVendor);
        this.serviceOffering = entityManager.merge(newServiceOffering);
        entityManager.flush();
    }

    @Test
    @DisplayName("Update of a Docker container version applies the whole DTO (deployment definition, options, requirements, ports)")
    public void updateDockerContainerVersionAppliesAllFields() throws Exception {
        var versionId = this.createVersion(this.dockerContainer("nginx", "latest",
                List.of(new ServiceOfferingEnvironmentVariable("A", "1"), new ServiceOfferingEnvironmentVariable("B", "2")),
                List.of(new DockerContainerPortMapping(8080, 80), new DockerContainerPortMapping(8443, 443))));
        var created = this.readBack(versionId).getCreated();

        var update = this.dto(versionId, "1.0.1", this.dockerContainer("nginx-edited", "1.27",
                List.of(new ServiceOfferingEnvironmentVariable("C", "3")),
                List.of(new DockerContainerPortMapping(9090, 90))));
        ((DockerContainerDeploymentDefinition) update.getDeploymentDefinition()).setRestartPolicy(DockerRestartPolicy.ON_FAILURE);
        update.setServiceOptionCategories(List.of(
                new ServiceOptionCategory(7, "Edited category", new ArrayList<>(List.of(
                        this.serviceOption("C", "Option C"))))));
        update.setServiceRequirements(List.of(this.requirement("edited-requirement")));
        update.setServicePorts(List.of(9090));
        update.setServiceRepositories(List.of(UUID.randomUUID()));
        this.serviceOfferingVersionHandler.createOrUpdateServiceOfferingVersionWithId(update);

        var saved = this.readBack(versionId);
        var softly = new SoftAssertions();
        softly.assertThat(saved.getVersion()).isEqualTo("1.0.1");
        softly.assertThat(saved.getDeploymentDefinition())
                .isInstanceOf(DockerContainerDeploymentDefinition.class)
                .usingRecursiveComparison().isEqualTo(update.getDeploymentDefinition());
        softly.assertThat(saved.getServiceOptionCategories())
                .usingRecursiveFieldByFieldElementComparator().isEqualTo(update.getServiceOptionCategories());
        softly.assertThat(saved.getServiceRequirements())
                .usingRecursiveFieldByFieldElementComparator().isEqualTo(update.getServiceRequirements());
        softly.assertThat(saved.getServicePorts()).isEqualTo(List.of(9090));
        softly.assertThat(saved.getServiceRepositories()).isEqualTo(update.getServiceRepositories());
        softly.assertThat(saved.getCreated()).isEqualTo(created);
        softly.assertThat(saved.getServiceOffering().getId()).isEqualTo(this.serviceOffering.getId());
        softly.assertAll();
    }

    @Test
    @DisplayName("Update of a Docker compose version applies the deployment definition")
    public void updateDockerComposeVersion() throws Exception {
        var initial = new DockerComposeDeploymentDefinition();
        initial.setComposeFile("services: {a: {image: nginx}}");
        initial.setDotEnvFile("A=1");
        initial.setEnvFiles(Map.of("a.env", "A=1", "b.env", "B=2"));
        var versionId = this.createVersion(initial);

        var edited = new DockerComposeDeploymentDefinition();
        edited.setComposeFile("services: {a: {image: nginx-edited}}");
        edited.setDotEnvFile("A=2");
        edited.setEnvFiles(Map.of("c.env", "C=3"));
        this.serviceOfferingVersionHandler.createOrUpdateServiceOfferingVersionWithId(this.dto(versionId, "1.0.0", edited));

        assertThat(this.readBack(versionId).getDeploymentDefinition())
                .isInstanceOf(DockerComposeDeploymentDefinition.class)
                .usingRecursiveComparison().isEqualTo(edited);
    }

    @Test
    @DisplayName("Invalid compose file is rejected on create and update, the stored version stays")
    public void invalidComposeFileIsRejected() throws Exception {
        var invalid = new DockerComposeDeploymentDefinition();
        invalid.setComposeFile("services: {a: {image: nginx, env_file: missing.env}}");
        assertThatThrownBy(() -> this.createVersion(invalid)).isInstanceOf(InvalidDockerComposeFileException.class);

        var valid = new DockerComposeDeploymentDefinition();
        valid.setComposeFile("services: {a: {image: nginx, networks: [default], user: '1000'}}");
        var versionId = this.createVersion(valid);
        assertThatThrownBy(() -> this.serviceOfferingVersionHandler.createOrUpdateServiceOfferingVersionWithId(
                this.dto(versionId, "1.0.0", invalid))).isInstanceOf(InvalidDockerComposeFileException.class);

        assertThat(this.readBack(versionId).getDeploymentDefinition()).usingRecursiveComparison().isEqualTo(valid);
    }

    @Test
    @DisplayName("Update of a Kubernetes version applies the deployment definition")
    public void updateKubernetesVersion() throws Exception {
        var initial = new KubernetesDeploymentDefinition();
        initial.setManifestFile("kind: Deployment # nginx");
        var versionId = this.createVersion(initial);

        var edited = new KubernetesDeploymentDefinition();
        edited.setManifestFile("kind: Deployment # nginx-edited");
        this.serviceOfferingVersionHandler.createOrUpdateServiceOfferingVersionWithId(this.dto(versionId, "1.0.0", edited));

        assertThat(this.readBack(versionId).getDeploymentDefinition())
                .isInstanceOf(KubernetesDeploymentDefinition.class)
                .usingRecursiveComparison().isEqualTo(edited);
    }

    @Test
    @DisplayName("Update of a CODESYS version applies the deployment definition")
    public void updateCodesysVersion() throws Exception {
        var initial = new CodesysDeploymentDefinition();
        initial.setApplicationPath("/service-offering/a/application.zip");
        var versionId = this.createVersion(initial);

        var edited = new CodesysDeploymentDefinition();
        edited.setApplicationPath("/service-offering/b/application.zip");
        this.serviceOfferingVersionHandler.createOrUpdateServiceOfferingVersionWithId(this.dto(versionId, "1.0.0", edited));

        assertThat(this.readBack(versionId).getDeploymentDefinition())
                .isInstanceOf(CodesysDeploymentDefinition.class)
                .usingRecursiveComparison().isEqualTo(edited);
    }

    @Test
    @DisplayName("Update of a CODESYS version without application path keeps the uploaded application")
    public void updateCodesysVersionWithoutApplicationPathKeepsPath() throws Exception {
        var initial = new CodesysDeploymentDefinition();
        initial.setApplicationPath("/service-offering/a/application.zip");
        var versionId = this.createVersion(initial);

        this.serviceOfferingVersionHandler.createOrUpdateServiceOfferingVersionWithId(
                this.dto(versionId, "1.0.1", new CodesysDeploymentDefinition()));

        var saved = this.readBack(versionId);
        assertThat(saved.getVersion()).isEqualTo("1.0.1");
        assertThat(((CodesysDeploymentDefinition) saved.getDeploymentDefinition()).getApplicationPath())
                .isEqualTo("/service-offering/a/application.zip");
    }

    @Test
    @DisplayName("Repeated updates apply the last one and keep a single version")
    public void repeatedUpdatesKeepOneVersionInServiceOffering() throws Exception {
        var versionId = this.createVersion(this.dockerContainer("nginx", "latest", List.of(), List.of()));

        this.serviceOfferingVersionHandler.createOrUpdateServiceOfferingVersionWithId(
                this.dto(versionId, "1.0.0", this.dockerContainer("nginx-edited", "latest", List.of(), List.of())));
        this.serviceOfferingVersionHandler.createOrUpdateServiceOfferingVersionWithId(
                this.dto(versionId, "1.0.0", this.dockerContainer("nginx-edited-2", "latest", List.of(), List.of())));
        entityManager.flush();

        var serviceOffering = entityManager.find(ServiceOffering.class, this.serviceOffering.getId());
        assertThat(serviceOffering.getVersions()).extracting(ServiceOfferingVersion::getId).containsExactly(versionId);
        assertThat(((DockerContainerDeploymentDefinition) this.readBack(versionId).getDeploymentDefinition()).getImageRepository())
                .isEqualTo("nginx-edited-2");
    }

    @Test
    @DisplayName("Update can change the deployment type")
    public void updateChangesDeploymentType() throws Exception {
        var versionId = this.createVersion(this.dockerContainer("nginx", "latest", List.of(), List.of()));

        var edited = new DockerComposeDeploymentDefinition();
        edited.setComposeFile("services: {a: {image: nginx}}");
        this.serviceOfferingVersionHandler.createOrUpdateServiceOfferingVersionWithId(this.dto(versionId, "1.0.0", edited));

        var saved = this.readBack(versionId);
        assertThat(saved.getDeploymentDefinition())
                .isInstanceOf(DockerComposeDeploymentDefinition.class)
                .usingRecursiveComparison().isEqualTo(edited);
    }

    @Test
    @DisplayName("Create keeps the whole DTO")
    public void createKeepsAllFields() throws Exception {
        var deploymentDefinition = this.dockerContainer("nginx", "latest",
                List.of(new ServiceOfferingEnvironmentVariable("A", "1")),
                List.of(new DockerContainerPortMapping(8080, 80)));
        var dto = this.dto(null, "1.0.0", deploymentDefinition);
        dto.setServiceOptionCategories(List.of(new ServiceOptionCategory(0, "Env", new ArrayList<>(List.of(
                this.serviceOption("A", "Option A"))))));
        dto.setServiceRequirements(List.of(this.requirement("requirement")));
        dto.setServicePorts(List.of(8080));

        var versionId = this.serviceOfferingVersionHandler.createServiceOfferingVersionWithAutoGeneratedId(dto).getId();

        var saved = this.readBack(versionId);
        assertThat(saved.getDeploymentDefinition()).usingRecursiveComparison().isEqualTo(deploymentDefinition);
        assertThat(saved.getServiceOptionCategories())
                .usingRecursiveFieldByFieldElementComparator().isEqualTo(dto.getServiceOptionCategories());
        assertThat(saved.getServiceRequirements())
                .usingRecursiveFieldByFieldElementComparator().isEqualTo(dto.getServiceRequirements());
        assertThat(saved.getServicePorts()).isEqualTo(List.of(8080));
    }

    @Test
    @DisplayName("Requirements update is persisted")
    public void updateServiceRequirementsIsPersisted() throws Exception {
        var versionId = this.createVersion(this.dockerContainer("nginx", "latest", List.of(), List.of()));

        this.serviceOfferingVersionHandler.updateServiceRequirements(this.serviceOffering.getId(), versionId,
                List.of(this.requirement("only-requirement")));

        assertThat(this.readBack(versionId).getServiceRequirements())
                .usingRecursiveFieldByFieldElementComparator()
                .isEqualTo(List.of(this.requirement("only-requirement")));
    }

    @Test
    @DisplayName("A version is not found or updated under another service offering")
    public void versionOfOtherServiceOfferingIsRejected() throws Exception {
        var versionId = this.createVersion(this.dockerContainer("nginx", "latest", List.of(), List.of()));
        var otherServiceOffering = new ServiceOffering(UUID.randomUUID());
        otherServiceOffering.setServiceCategory(this.serviceOffering.getServiceCategory());
        otherServiceOffering.setServiceVendor(this.serviceOffering.getServiceVendor());
        otherServiceOffering = entityManager.merge(otherServiceOffering);
        entityManager.flush();
        var otherServiceOfferingId = otherServiceOffering.getId();

        assertThatThrownBy(() -> this.serviceOfferingVersionHandler.getServiceOfferingVersionById(otherServiceOfferingId, versionId))
                .isInstanceOf(ServiceOfferingVersionNotFoundException.class);

        var update = this.dto(versionId, "1.0.0", this.dockerContainer("nginx-edited", "latest", List.of(), List.of()));
        update.setServiceOfferingId(otherServiceOfferingId);
        assertThatThrownBy(() -> this.serviceOfferingVersionHandler.createOrUpdateServiceOfferingVersionWithId(update))
                .isInstanceOf(ServiceOfferingVersionCreateException.class);

        assertThat(((DockerContainerDeploymentDefinition) this.readBack(versionId).getDeploymentDefinition()).getImageRepository())
                .isEqualTo("nginx");
    }

    private ServiceOffering otherServiceOffering() {
        var otherServiceOffering = new ServiceOffering(UUID.randomUUID());
        otherServiceOffering.setServiceCategory(this.serviceOffering.getServiceCategory());
        otherServiceOffering.setServiceVendor(this.serviceOffering.getServiceVendor());
        otherServiceOffering = entityManager.merge(otherServiceOffering);
        entityManager.flush();
        return otherServiceOffering;
    }

    private static List<ServiceOfferingVersionDependency> dependsOn(UUID serviceOfferingId) {
        return new ArrayList<>(List.of(new ServiceOfferingVersionDependency(serviceOfferingId, ">=1.0.0",
                ServiceOfferingVersionDependencyScope.SAME_RESOURCE)));
    }

    @Test
    @DisplayName("An update without dependencies keeps them, an empty list removes them")
    public void updateWithoutDependenciesKeepsThem() throws Exception {
        var otherOfferingId = this.otherServiceOffering().getId();
        var dto = this.dto(null, "1.0.0", this.dockerContainer("nginx", "latest", List.of(), List.of()));
        dto.setDependencies(dependsOn(otherOfferingId));
        var versionId = this.serviceOfferingVersionHandler.createServiceOfferingVersionWithAutoGeneratedId(dto).getId();
        entityManager.flush();
        entityManager.clear();

        // Like an older client that does not know the field
        var update = this.dto(versionId, "1.0.1", this.dockerContainer("nginx", "1.27", List.of(), List.of()));
        assertThat(update.getDependencies()).isNull();
        this.serviceOfferingVersionHandler.createOrUpdateServiceOfferingVersionWithId(update);
        var saved = this.readBack(versionId);
        assertThat(saved.getVersion()).isEqualTo("1.0.1");
        assertThat(saved.getDependencies()).singleElement()
                .satisfies(d -> assertThat(d.getServiceOfferingId()).isEqualTo(otherOfferingId));

        var clear = this.dto(versionId, "1.0.1", this.dockerContainer("nginx", "1.27", List.of(), List.of()));
        clear.setDependencies(new ArrayList<>());
        this.serviceOfferingVersionHandler.createOrUpdateServiceOfferingVersionWithId(clear);
        assertThat(this.readBack(versionId).getDependencies()).isEmpty();
    }

    @Test
    @DisplayName("Dependencies on the own offering and cycles are rejected")
    public void invalidDependenciesAreRejected() throws Exception {
        var ownOfferingId = this.serviceOffering.getId();
        var selfDependent = this.dto(null, "1.0.0", this.dockerContainer("nginx", "latest", List.of(), List.of()));
        selfDependent.setDependencies(dependsOn(ownOfferingId));
        assertThatThrownBy(() -> this.serviceOfferingVersionHandler.createServiceOfferingVersionWithAutoGeneratedId(selfDependent))
                .isInstanceOf(InvalidServiceOfferingVersionDependencyException.class)
                .hasMessageContaining("own service offering");

        // Other offering B: 1.0.0 depends on nothing, latest version 2.0.0 depends on A
        var otherOffering = this.otherServiceOffering();
        var otherV1 = this.dto(null, "1.0.0", this.dockerContainer("b", "1", List.of(), List.of()));
        otherV1.setServiceOfferingId(otherOffering.getId());
        this.serviceOfferingVersionHandler.createServiceOfferingVersionWithAutoGeneratedId(otherV1);
        var otherV2 = this.dto(null, "2.0.0", this.dockerContainer("b", "2", List.of(), List.of()));
        otherV2.setServiceOfferingId(otherOffering.getId());
        otherV2.setDependencies(dependsOn(ownOfferingId));
        this.serviceOfferingVersionHandler.createServiceOfferingVersionWithAutoGeneratedId(otherV2);
        entityManager.flush();
        entityManager.clear();

        // A -> B (latest version 2.0.0 -> A): cycle
        var cyclic = this.dto(null, "1.0.0", this.dockerContainer("nginx", "latest", List.of(), List.of()));
        cyclic.setDependencies(dependsOn(otherOffering.getId()));
        assertThatThrownBy(() -> this.serviceOfferingVersionHandler.createServiceOfferingVersionWithAutoGeneratedId(cyclic))
                .isInstanceOf(InvalidServiceOfferingVersionDependencyException.class)
                .hasMessageContaining("cycle")
                .hasMessageContaining(ownOfferingId + " -> " + otherOffering.getId() + " -> " + ownOfferingId);
    }

    /** B: 1.0.0 depends on A, latest 2.0.0 depends on nothing; A: 1.0.0 depends on B (no cycle, as 2.0.0 is B's latest) */
    private java.util.UUID[] offeringBWithOlderVersionDependingOnA() throws Exception {
        var otherOffering = this.otherServiceOffering();
        var otherV1 = this.dto(null, "1.0.0", this.dockerContainer("b", "1", List.of(), List.of()));
        otherV1.setServiceOfferingId(otherOffering.getId());
        otherV1.setDependencies(dependsOn(this.serviceOffering.getId()));
        var b1 = this.serviceOfferingVersionHandler.createServiceOfferingVersionWithAutoGeneratedId(otherV1);
        var otherV2 = this.dto(null, "2.0.0", this.dockerContainer("b", "2", List.of(), List.of()));
        otherV2.setServiceOfferingId(otherOffering.getId());
        var b2 = this.serviceOfferingVersionHandler.createServiceOfferingVersionWithAutoGeneratedId(otherV2);
        var a = this.dto(null, "1.0.0", this.dockerContainer("nginx", "latest", List.of(), List.of()));
        a.setDependencies(dependsOn(otherOffering.getId()));
        this.serviceOfferingVersionHandler.createServiceOfferingVersionWithAutoGeneratedId(a);
        entityManager.flush();
        entityManager.clear();
        return new java.util.UUID[]{otherOffering.getId(), b1.getId(), b2.getId()};
    }

    @Test
    @DisplayName("Changing the version value so that a version with a cyclic dependency becomes the latest one is rejected")
    public void versionChangeCannotBypassTheCycleCheck() throws Exception {
        var b = this.offeringBWithOlderVersionDependingOnA();
        // Update of B 1.0.0 without dependencies (they are kept) but as 3.0.0: becomes B's latest version, B -> A -> B
        var update = this.dto(b[1], "3.0.0", this.dockerContainer("b", "1", List.of(), List.of()));
        update.setServiceOfferingId(b[0]);
        update.setDependencies(null);
        assertThatThrownBy(() -> this.serviceOfferingVersionHandler.createOrUpdateServiceOfferingVersionWithId(update))
                .isInstanceOf(InvalidServiceOfferingVersionDependencyException.class)
                .hasMessageContaining("cycle");
    }

    @Test
    @DisplayName("Deleting the latest version so that an older one with a cyclic dependency becomes the latest one is rejected")
    public void deleteCannotBypassTheCycleCheck() throws Exception {
        var b = this.offeringBWithOlderVersionDependingOnA();
        assertThatThrownBy(() -> this.serviceOfferingVersionHandler.deleteServiceOfferingVersionById(b[0], b[2]))
                .isInstanceOf(InvalidServiceOfferingVersionDependencyException.class)
                .hasMessageContaining("cycle");
        // the version is still there
        assertThat(this.serviceOfferingVersionHandler.getServiceOfferingVersionById(b[0], b[2])).isNotNull();
    }

    @Test
    @DisplayName("A dependency on an offering imported later is accepted, the offering then takes part in the cycle check")
    public void dependencyOnOfferingImportedLaterIsAccepted() throws Exception {
        var ownOfferingId = this.serviceOffering.getId();
        var laterOfferingId = UUID.randomUUID();

        // Imported first: depends on an offering that does not exist yet (warning only)
        var dto = this.dto(null, "1.0.0", this.dockerContainer("nginx", "latest", List.of(), List.of()));
        dto.setDependencies(dependsOn(laterOfferingId));
        var versionId = this.serviceOfferingVersionHandler.createServiceOfferingVersionWithAutoGeneratedId(dto).getId();
        entityManager.flush();
        entityManager.clear();
        assertThat(this.readBack(versionId).getDependencies()).singleElement()
                .satisfies(d -> assertThat(d.getServiceOfferingId()).isEqualTo(laterOfferingId));

        // Imported later with that id
        var laterOffering = new ServiceOffering(laterOfferingId);
        laterOffering.setServiceCategory(this.serviceOffering.getServiceCategory());
        laterOffering.setServiceVendor(this.serviceOffering.getServiceVendor());
        entityManager.merge(laterOffering);
        entityManager.flush();
        var laterVersion = this.dto(null, "1.0.0", this.dockerContainer("later", "1", List.of(), List.of()));
        laterVersion.setServiceOfferingId(laterOfferingId);
        this.serviceOfferingVersionHandler.createServiceOfferingVersionWithAutoGeneratedId(laterVersion);

        // It is part of the dependency graph now: depending back on the first offering is a cycle
        var cyclic = this.dto(null, "2.0.0", this.dockerContainer("later", "2", List.of(), List.of()));
        cyclic.setServiceOfferingId(laterOfferingId);
        cyclic.setDependencies(dependsOn(ownOfferingId));
        assertThatThrownBy(() -> this.serviceOfferingVersionHandler.createServiceOfferingVersionWithAutoGeneratedId(cyclic))
                .isInstanceOf(InvalidServiceOfferingVersionDependencyException.class)
                .hasMessageContaining(laterOfferingId + " -> " + ownOfferingId + " -> " + laterOfferingId);
    }

    @Test
    @DisplayName("The bill of materials is stored apart from the version and kept by an update without one")
    public void billOfMaterialsIsStoredInItsOwnTable() throws Exception {
        var bom = "{\"bomFormat\":\"CycloneDX\",\"specVersion\":\"1.6\",\"components\":[]}";
        var dto = this.dto(null, "1.0.0", this.dockerContainer("nginx", "latest", List.of(), List.of()));
        dto.setBillOfMaterials(bom);
        var versionId = this.serviceOfferingVersionHandler.createServiceOfferingVersionWithAutoGeneratedId(dto).getId();
        entityManager.flush();
        entityManager.clear();
        assertThat(this.serviceOfferingVersionHandler.getBillOfMaterials(this.serviceOffering.getId(), versionId)).isEqualTo(bom);
        assertThat(this.serviceOfferingVersionHandler.getVersionIdsWithBillOfMaterials(List.of(versionId))).containsExactly(versionId);

        this.serviceOfferingVersionHandler.createOrUpdateServiceOfferingVersionWithId(
                this.dto(versionId, "1.0.1", this.dockerContainer("nginx", "latest", List.of(), List.of())));
        entityManager.flush();
        entityManager.clear();
        assertThat(billOfMaterialsJpaRepository.findContentByServiceOfferingVersionId(versionId)).contains(bom);

        var tooLarge = "{\"bomFormat\":\"CycloneDX\",\"specVersion\":\"1.6\",\"x\":\"" + "a".repeat(2000) + "\"}";
        assertThatThrownBy(() -> this.serviceOfferingVersionHandler.setBillOfMaterials(this.serviceOffering.getId(), versionId, tooLarge))
                .isInstanceOf(BillOfMaterialsTooLargeException.class);

        this.serviceOfferingVersionHandler.deleteBillOfMaterials(this.serviceOffering.getId(), versionId);
        assertThat(this.serviceOfferingVersionHandler.hasBillOfMaterials(versionId)).isFalse();
    }

    private UUID createVersion(DeploymentDefinition deploymentDefinition) throws Exception {
        var dto = this.dto(null, "1.0.0", deploymentDefinition);
        dto.setServiceOptionCategories(List.of(
                new ServiceOptionCategory(0, "Env", new ArrayList<>(List.of(
                        this.serviceOption("A", "Option A"), this.serviceOption("B", "Option B")))),
                new ServiceOptionCategory(1, "Ports", new ArrayList<>(List.of(
                        this.serviceOption("8080", "Port"))))));
        dto.setServiceRequirements(List.of(this.requirement("requirement-1"), this.requirement("requirement-2")));
        dto.setServicePorts(List.of(8080, 8443));
        var versionId = this.serviceOfferingVersionHandler.createServiceOfferingVersionWithAutoGeneratedId(dto).getId();
        entityManager.flush();
        entityManager.clear();
        return versionId;
    }

    private ServiceOfferingVersion readBack(UUID versionId) {
        entityManager.flush();
        entityManager.clear();
        return serviceOfferingVersionJpaRepository.findById(versionId).orElseThrow();
    }

    private ServiceOfferingVersionDTOApi dto(UUID id, String version, DeploymentDefinition deploymentDefinition) {
        var dto = new ServiceOfferingVersionDTOApi();
        dto.setId(id);
        dto.setServiceOfferingId(this.serviceOffering.getId());
        dto.setVersion(version);
        dto.setDeploymentDefinition(deploymentDefinition);
        return dto;
    }

    private DockerContainerDeploymentDefinition dockerContainer(String imageRepository, String imageTag,
                                                                List<ServiceOfferingEnvironmentVariable> environmentVariables,
                                                                List<DockerContainerPortMapping> portMappings) {
        var deploymentDefinition = new DockerContainerDeploymentDefinition();
        deploymentDefinition.setImageRepository(imageRepository);
        deploymentDefinition.setImageTag(imageTag);
        deploymentDefinition.setEnvironmentVariables(new ArrayList<>(environmentVariables));
        deploymentDefinition.setPortMappings(new ArrayList<>(portMappings));
        return deploymentDefinition;
    }

    private ServiceOption serviceOption(String key, String name) {
        return new ServiceOption("", key, name, name + " description", ServiceOptionType.ENVIRONMENT_VARIABLE,
                "default-" + key, ServiceOptionValueType.STRING, true, true);
    }

    private ServiceRequirement requirement(String key) {
        var requirement = new ServiceRequirement();
        requirement.setKey(key);
        requirement.setName(key + " name");
        return requirement;
    }
}
