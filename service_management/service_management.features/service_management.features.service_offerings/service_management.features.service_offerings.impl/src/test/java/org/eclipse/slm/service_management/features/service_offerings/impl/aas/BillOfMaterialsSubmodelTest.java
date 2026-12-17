package org.eclipse.slm.service_management.features.service_offerings.impl.aas;

import org.eclipse.digitaltwin.aas4j.v3.model.File;
import org.eclipse.digitaltwin.aas4j.v3.model.Property;
import org.eclipse.digitaltwin.aas4j.v3.model.ReferenceTypes;
import org.eclipse.digitaltwin.aas4j.v3.model.Submodel;
import org.eclipse.digitaltwin.aas4j.v3.model.SubmodelElement;
import org.eclipse.digitaltwin.aas4j.v3.model.SubmodelElementCollection;
import org.eclipse.digitaltwin.aas4j.v3.model.SubmodelElementList;
import org.eclipse.slm.aas.core.version.ApiVersion;
import org.eclipse.slm.aas.server.core.provider.RequestContext;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceOffering;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersion;
import org.eclipse.slm.service_management.features.service_offerings.impl.bom.BillOfMaterialsSummaryCache;
import org.eclipse.slm.service_management.features.service_offerings.impl.bom.CycloneDxBomTest;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions.ServiceOfferingVersionBillOfMaterialsJpaRepository;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions.ServiceOfferingVersionJpaRepository;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BillOfMaterialsSubmodelTest {

    private final ServiceOfferingVersionJpaRepository repository = mock(ServiceOfferingVersionJpaRepository.class);

    private final ServiceOfferingVersionBillOfMaterialsJpaRepository bomRepository =
            mock(ServiceOfferingVersionBillOfMaterialsJpaRepository.class);

    private final BillOfMaterialsSummaryCache cache = new BillOfMaterialsSummaryCache(bomRepository, 2000);

    private final BillOfMaterialsSubmodelProvider provider =
            new BillOfMaterialsSubmodelProvider(repository, cache, "https://slm.example/service-management/");

    private ServiceOfferingVersion version(String billOfMaterials) {
        var offering = new ServiceOffering();
        offering.setId(UUID.randomUUID());
        offering.setName("Example offering");
        var version = new ServiceOfferingVersion(UUID.randomUUID(), offering, "2.1.0", null);
        when(bomRepository.findContentByServiceOfferingVersionId(version.getId()))
                .thenReturn(Optional.ofNullable(billOfMaterials));
        return version;
    }

    private static SubmodelElement element(List<SubmodelElement> elements, String idShort) {
        return elements.stream().filter(e -> idShort.equals(e.getIdShort())).findFirst().orElseThrow();
    }

    private static String value(List<SubmodelElement> elements, String idShort) {
        return ((Property) element(elements, idShort)).getValue();
    }

    private Submodel submodelOf(ServiceOfferingVersion version) {
        when(repository.findById(version.getId())).thenReturn(Optional.of(version));
        return provider.getSubmodel("BillOfMaterials-" + version.getId(), RequestContext.of(ApiVersion.V3_0)).orElseThrow();
    }

    @Test
    void submodelReferencesTheFullBomAndListsTheComponents() {
        var version = version(CycloneDxBomTest.mlBom());

        var submodel = submodelOf(version);

        assertThat(submodel.getId()).isEqualTo("BillOfMaterials-" + version.getId());
        assertThat(submodel.getIdShort()).isEqualTo("BillOfMaterials");
        assertThat(submodel.getSemanticId().getType()).isEqualTo(ReferenceTypes.MODEL_REFERENCE);
        assertThat(submodel.getSemanticId().getKeys().get(0).getValue()).isEqualTo(BillOfMaterialsSubmodel.SEMANTIC_ID_VALUE);

        var elements = submodel.getSubmodelElements();
        var file = (File) element(elements, "BillOfMaterialsFile");
        assertThat(file.getContentType()).isEqualTo("application/vnd.cyclonedx+json");
        assertThat(file.getValue()).isEqualTo("https://slm.example/service-management/services/offerings/"
                + version.getServiceOffering().getId() + "/versions/" + version.getId() + "/bill-of-materials");
        assertThat(value(elements, "SpecVersion")).isEqualTo("1.6");
        assertThat(value(elements, "SubjectName")).isEqualTo("example-agent");

        assertThat(value(elements, "ComponentCount")).isEqualTo("3");
        assertThat(value(elements, "ComponentsTruncated")).isEqualTo("false");

        var components = (SubmodelElementList) element(elements, "Components");
        assertThat(components.getValue()).hasSize(3);
        // Elements of a list have no idShort (AASd-120)
        assertThat(components.getValue()).allSatisfy(c -> assertThat(c.getIdShort()).isNull());

        var image = ((SubmodelElementCollection) components.getValue().get(0)).getValue();
        assertThat(value(image, "Name")).isEqualTo("example-agent");
        assertThat(value(image, "Type")).isEqualTo("container");
        assertThat(value(image, "Purl")).isEqualTo("pkg:oci/example-agent@sha256%3Aabc");
        assertThat(value(image, "Sha256")).isEqualTo("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855");
        assertThat(value(image, "Licenses")).isEqualTo("Apache-2.0");
        assertThat(image).noneMatch(e -> "ModelCard".equals(e.getIdShort()));

        var model = ((SubmodelElementCollection) components.getValue().get(2)).getValue();
        assertThat(value(model, "Type")).isEqualTo("machine-learning-model");
        var modelCard = ((SubmodelElementCollection) element(model, "ModelCard")).getValue();
        assertThat(value(modelCard, "Task")).isEqualTo("text-generation");
        assertThat(value(modelCard, "ArchitectureFamily")).isEqualTo("llama");
        assertThat(value(modelCard, "Quantization")).isEqualTo("Q4_K_M");
        assertThat(value(modelCard, "Datasets")).isEqualTo("dataset-1, example-corpus");
    }

    @Test
    void componentsAreCappedAndTheTruncationIsNoted() {
        var limitedProvider = new BillOfMaterialsSubmodelProvider(repository,
                new BillOfMaterialsSummaryCache(bomRepository, 2), "https://slm.example");
        var version = version(CycloneDxBomTest.mlBom());
        when(repository.findById(version.getId())).thenReturn(Optional.of(version));

        var elements = limitedProvider.getSubmodel("BillOfMaterials-" + version.getId(),
                RequestContext.of(ApiVersion.V3_0)).orElseThrow().getSubmodelElements();

        assertThat(((SubmodelElementList) element(elements, "Components")).getValue()).hasSize(2);
        assertThat(value(elements, "ComponentCount")).isEqualTo("3");
        assertThat(value(elements, "ComponentsTruncated")).isEqualTo("true");
    }

    @Test
    void parsedBomIsCachedUntilInvalidated() {
        var version = version(CycloneDxBomTest.mlBom());

        submodelOf(version);
        submodelOf(version);
        verify(bomRepository, times(1)).findContentByServiceOfferingVersionId(version.getId());

        cache.invalidate(version.getId());
        submodelOf(version);
        verify(bomRepository, times(2)).findContentByServiceOfferingVersionId(version.getId());
    }

    @Test
    void semanticIdsUseHttps() {
        var submodel = submodelOf(version(CycloneDxBomTest.mlBom()));

        assertThat(BillOfMaterialsSubmodel.SEMANTIC_ID_VALUE).isEqualTo("https://eclipse.dev/slm/aas/sm/BillOfMaterials");
        assertThat(submodel.getSubmodelElements()).allSatisfy(e -> assertThat(e.getSemanticId().getKeys().get(0).getValue())
                .startsWith("https://eclipse.dev/slm/aas/sm/BillOfMaterials/"));
    }

    @Test
    void noSubmodelWithoutBom() {
        var version = version(null);
        when(repository.findById(version.getId())).thenReturn(Optional.of(version));

        assertThat(provider.getSubmodel("BillOfMaterials-" + version.getId(), RequestContext.of(ApiVersion.V3_0))).isEmpty();
    }

    @Test
    void providerClaimsOnlyItsOwnPrefix() {
        var id = UUID.randomUUID();

        assertThat(provider.handles("BillOfMaterials-" + id)).isTrue();
        assertThat(provider.handles("SoftwareNameplate-" + id)).isFalse();
        assertThat(provider.handles("BillOfMaterials-not-a-uuid")).isFalse();
    }
}
