package org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions;

import org.eclipse.slm.common.utils.objectmapper.ObjectMapperUtils;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.InvalidServiceOfferingVersionDependencyException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersion;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersionDTOApi;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.dependencies.ServiceOfferingVersionDependency;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.dependencies.ServiceOfferingVersionDependencyScope;
import org.eclipse.slm.service_management.features.service_offerings.impl.DTOConfig;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ServiceOfferingVersionHandlerBomAndDependenciesTest {

    private static final String BOM = "{\"bomFormat\":\"CycloneDX\",\"specVersion\":\"1.6\"}";

    @BeforeAll
    static void init() {
        DTOConfig.configureModelMapper();
    }

    private static ServiceOfferingVersionDependency dependency(String range) {
        return dependency(UUID.randomUUID(), range);
    }

    private static ServiceOfferingVersionDependency dependency(UUID serviceOfferingId, String range) {
        return new ServiceOfferingVersionDependency(serviceOfferingId, range, ServiceOfferingVersionDependencyScope.SAME_RESOURCE);
    }

    @Test
    void updateReplacesDependenciesOnlyIfTheUpdateHasThem() {
        var saved = new ServiceOfferingVersion(UUID.randomUUID(), null, "1.0.0", null);
        var storedDependency = dependency(">=1.0");
        saved.setDependencies(List.of(storedDependency));
        var update = new ServiceOfferingVersion(saved.getId(), null, "1.0.1", null);

        // Update without dependencies (null in the DTO): keeps them
        ServiceOfferingVersionHandler.applyUpdate(saved, update, false);
        assertThat(saved.getVersion()).isEqualTo("1.0.1");
        assertThat(saved.getDependencies()).containsExactly(storedDependency);

        var newDependency = dependency("<2.0");
        update.setDependencies(List.of(newDependency));
        ServiceOfferingVersionHandler.applyUpdate(saved, update, true);
        assertThat(saved.getDependencies()).containsExactly(newDependency);

        // Empty list: removes them
        update.setDependencies(List.of());
        ServiceOfferingVersionHandler.applyUpdate(saved, update, true);
        assertThat(saved.getDependencies()).isEmpty();
    }

    @Test
    void dependenciesAreNullInADtoWithoutThem() {
        var json = JsonMapper.builder().build();
        var withoutDependencies = json.readValue("{\"version\":\"1.0\"}", ServiceOfferingVersionDTOApi.class);
        assertThat(withoutDependencies.getDependencies()).isNull();
        // A client using the DTO class does not send them either if it did not set them
        assertThat(json.writeValueAsString(new ServiceOfferingVersionDTOApi())).doesNotContain("dependencies");

        var empty = json.readValue("{\"version\":\"1.0\",\"dependencies\":[]}", ServiceOfferingVersionDTOApi.class);
        assertThat(empty.getDependencies()).isEmpty();

        // Mapped to the entity, missing dependencies become an empty list (the handler then keeps the stored ones)
        assertThat(ObjectMapperUtils.map(withoutDependencies, ServiceOfferingVersion.class).getDependencies()).isEmpty();
    }

    @Test
    void dependenciesNeedOfferingAndValidRange() {
        ServiceOfferingVersionHandler.validateDependencies(List.of(dependency(">=1.2.0 <2.0.0"), dependency("")));

        assertThatThrownBy(() -> ServiceOfferingVersionHandler.validateDependencies(List.of(dependency(">=x <"))))
                .isInstanceOf(InvalidServiceOfferingVersionDependencyException.class);
        var withoutOffering = dependency(">=1.0");
        withoutOffering.setServiceOfferingId(null);
        assertThatThrownBy(() -> ServiceOfferingVersionHandler.validateDependencies(List.of(withoutOffering)))
                .isInstanceOf(InvalidServiceOfferingVersionDependencyException.class);
    }

    @Test
    void findsCyclesThroughOtherOfferings() {
        var a = UUID.randomUUID();
        var b = UUID.randomUUID();
        var c = UUID.randomUUID();
        var d = UUID.randomUUID();

        // A -> B -> A
        assertThat(ServiceOfferingVersionHandler.findDependencyCycle(a, List.of(dependency(b, "")),
                Map.of(b, Set.of(a))::get)).containsExactly(a, b, a);
        // A -> D, A -> B -> C -> A
        assertThat(ServiceOfferingVersionHandler.findDependencyCycle(a, List.of(dependency(d, ""), dependency(b, "")),
                Map.of(b, Set.of(c), c, Set.of(a), d, Set.<UUID>of())::get)).containsExactly(a, b, c, a);
        // A -> B -> C, B -> D -> C: no cycle (diamond), and a cycle among others (C <-> D) does not loop forever
        assertThat(ServiceOfferingVersionHandler.findDependencyCycle(a, List.of(dependency(b, "")),
                Map.of(b, Set.of(c, d), c, Set.of(d), d, Set.of(c))::get)).isEmpty();
    }

    @Test
    void dtoMappingCarriesDependencies() {
        var version = new ServiceOfferingVersion(UUID.randomUUID(), null, "1.0.0", null);
        var dependency = dependency(">=1.0");
        version.setDependencies(List.of(dependency));

        var dto = ObjectMapperUtils.map(version, ServiceOfferingVersionDTOApi.class);
        assertThat(dto.getDependencies()).singleElement().satisfies(d -> {
            assertThat(d.getServiceOfferingId()).isEqualTo(dependency.getServiceOfferingId());
            assertThat(d.getVersionRange()).isEqualTo(">=1.0");
            assertThat(d.getScope()).isEqualTo(ServiceOfferingVersionDependencyScope.SAME_RESOURCE);
        });

        var back = ObjectMapperUtils.map(dto, ServiceOfferingVersion.class);
        assertThat(back.getDependencies()).hasSize(1);
    }

    @Test
    void bomIsWriteOnlyAndHasBillOfMaterialsReadOnlyInJson() {
        var dto = new ServiceOfferingVersionDTOApi();
        dto.setBillOfMaterials(BOM);
        dto.setHasBillOfMaterials(true);
        var json = JsonMapper.builder().build().writeValueAsString(dto);

        assertThat(json).doesNotContain("bomFormat").contains("\"hasBillOfMaterials\":true");

        var read = JsonMapper.builder().build().readValue(
                "{\"version\":\"1.0\",\"billOfMaterials\":\"" + BOM.replace("\"", "\\\"") + "\",\"hasBillOfMaterials\":true}",
                ServiceOfferingVersionDTOApi.class);
        assertThat(read.getBillOfMaterials()).isEqualTo(BOM);
        assertThat(read.getHasBillOfMaterials()).isNull();
    }
}
