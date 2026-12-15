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
        return new ServiceOfferingVersionDependency(UUID.randomUUID(), range, ServiceOfferingVersionDependencyScope.SAME_RESOURCE);
    }

    @Test
    void updateReplacesDependenciesAndKeepsBomIfUpdateHasNone() {
        var saved = new ServiceOfferingVersion(UUID.randomUUID(), null, "1.0.0", null);
        saved.setBillOfMaterials(BOM);
        saved.setDependencies(List.of(dependency(">=1.0")));
        var update = new ServiceOfferingVersion(saved.getId(), null, "1.0.0", null);
        var newDependency = dependency("<2.0");
        update.setDependencies(List.of(newDependency));

        ServiceOfferingVersionHandler.applyUpdate(saved, update);

        assertThat(saved.getDependencies()).containsExactly(newDependency);
        assertThat(saved.getBillOfMaterials()).isEqualTo(BOM);

        var otherBom = "{\"bomFormat\":\"CycloneDX\",\"specVersion\":\"1.5\"}";
        update.setBillOfMaterials(otherBom);
        ServiceOfferingVersionHandler.applyUpdate(saved, update);
        assertThat(saved.getBillOfMaterials()).isEqualTo(otherBom);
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
    void dtoMappingCarriesDependenciesAndBom() {
        var version = new ServiceOfferingVersion(UUID.randomUUID(), null, "1.0.0", null);
        var dependency = dependency(">=1.0");
        version.setDependencies(List.of(dependency));
        version.setBillOfMaterials(BOM);

        var dto = ObjectMapperUtils.map(version, ServiceOfferingVersionDTOApi.class);
        assertThat(dto.getDependencies()).singleElement().satisfies(d -> {
            assertThat(d.getServiceOfferingId()).isEqualTo(dependency.getServiceOfferingId());
            assertThat(d.getVersionRange()).isEqualTo(">=1.0");
            assertThat(d.getScope()).isEqualTo(ServiceOfferingVersionDependencyScope.SAME_RESOURCE);
        });
        assertThat(dto.getHasBillOfMaterials()).isTrue();

        var back = ObjectMapperUtils.map(dto, ServiceOfferingVersion.class);
        assertThat(back.getDependencies()).hasSize(1);
        assertThat(back.getBillOfMaterials()).isEqualTo(BOM);
    }

    @Test
    void bomIsWriteOnlyInJson() {
        var dto = new ServiceOfferingVersionDTOApi();
        dto.setBillOfMaterials(BOM);
        var json = JsonMapper.builder().build().writeValueAsString(dto);

        assertThat(json).doesNotContain("bomFormat").contains("\"hasBillOfMaterials\":true");

        var read = JsonMapper.builder().build().readValue(
                "{\"version\":\"1.0\",\"billOfMaterials\":\"" + BOM.replace("\"", "\\\"") + "\",\"hasBillOfMaterials\":false}",
                ServiceOfferingVersionDTOApi.class);
        assertThat(read.getBillOfMaterials()).isEqualTo(BOM);
    }
}
