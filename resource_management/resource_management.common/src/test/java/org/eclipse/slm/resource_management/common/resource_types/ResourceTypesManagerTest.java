package org.eclipse.slm.resource_management.common.resource_types;

import java.util.stream.Stream;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.never;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.anyInt;
import org.eclipse.digitaltwin.aas4j.v3.model.KeyTypes;
import org.eclipse.digitaltwin.aas4j.v3.model.ReferenceTypes;
import org.eclipse.digitaltwin.aas4j.v3.model.Submodel;
import org.eclipse.digitaltwin.aas4j.v3.model.SubmodelDescriptor;
import org.eclipse.digitaltwin.aas4j.v3.model.SubmodelElement;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultAssetAdministrationShell;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultEndpoint;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultKey;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultLangStringTextType;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultMultiLanguageProperty;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultProperty;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultProtocolInformation;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultReference;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultSubmodel;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultSubmodelDescriptor;
import org.eclipse.slm.aas.clients.shellrepository.AasRepositoryClient;
import org.eclipse.slm.aas.clients.shellrepository.AasRepositoryClientFactory;
import org.eclipse.slm.aas.clients.submodelregistry.SubmodelRegistryClient;
import org.eclipse.slm.aas.clients.submodelregistry.SubmodelRegistryClientFactory;
import org.eclipse.slm.aas.clients.submodelrepository.SubmodelRepositoryClient;
import org.eclipse.slm.aas.clients.submodelrepository.SubmodelRepositoryClientFactory;
import org.eclipse.slm.aas.submodeltemplates.IDTASubmodelTemplates;
import org.eclipse.slm.resource_management.common.resources.ResourceType;
import org.junit.jupiter.api.Test;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ResourceTypesManagerTest {

    // The registry holds the external URL (behind Traefik), the resource management reaches the repository internally
    private static final String EXTERNAL_REPOSITORY_URL = "https://slm.example.org:443/aas/environment";
    private static final String INTERNAL_REPOSITORY_URL = "http://aas-environment:8081/aas/environment";

    private final AasRepositoryClient aasRepository = mock(AasRepositoryClient.class);
    private final SubmodelRegistryClient submodelRegistry = mock(SubmodelRegistryClient.class);
    private final SubmodelRepositoryClient submodelRepository = mock(SubmodelRepositoryClient.class);

    private ResourceTypesManager manager() {
        var aasRepositoryFactory = mock(AasRepositoryClientFactory.class, RETURNS_DEEP_STUBS);
        var submodelRegistryFactory = mock(SubmodelRegistryClientFactory.class, RETURNS_DEEP_STUBS);
        var submodelRepositoryFactory = mock(SubmodelRepositoryClientFactory.class, RETURNS_DEEP_STUBS);
        when(aasRepositoryFactory.clientBuilder().apiVersion(any()).build()).thenReturn(aasRepository);
        when(submodelRegistryFactory.clientBuilder().apiVersion(any()).build()).thenReturn(submodelRegistry);
        when(submodelRepositoryFactory.clientBuilder().apiVersion(any()).build()).thenReturn(submodelRepository);
        when(submodelRepository.baseUrl()).thenReturn(INTERNAL_REPOSITORY_URL);
        return new ResourceTypesManager(aasRepositoryFactory, submodelRegistryFactory, submodelRepositoryFactory);
    }

    @Test
    void typesAreDerivedFromNameplatesReadInternallyFromTheRepository() {
        var raspi1 = UUID.randomUUID();
        var raspi2 = UUID.randomUUID();
        var nuc = UUID.randomUUID();
        var uiDevice = UUID.randomUUID();
        var nameplates = List.of(
                nameplateV2(raspi1, "Raspberry Pi Foundation", "Raspberry Pi 4"),
                nameplateV2(raspi2, "Raspberry Pi Foundation", "Raspberry Pi 4"),
                nameplateV3(nuc, "Intel Corporation", productType("NUC12WSKI7")),
                // created in the UI: no ManufacturerProductType, only the product designation
                nameplateV3(uiDevice, "Google LLC.", mlp("ManufacturerProductDesignation", "en", "Coral Dev Board"))
        );
        when(aasRepository.streamAllShells()).thenReturn(nameplates.stream().map(n -> shellReferencing(n)));
        when(submodelRegistry.streamAllSubmodelDescriptors()).thenReturn(nameplates.stream().map(ResourceTypesManagerTest::descriptor));
        for (var nameplate : nameplates) {
            when(submodelRepository.findSubmodel(nameplate.getId())).thenReturn(Optional.of(nameplate));
        }

        var types = manager().getResourceTypes().stream()
                .sorted(Comparator.comparing(ResourceType::getTypeName))
                .toList();

        assertEquals(List.of("Coral Dev Board", "NUC12WSKI7", "Raspberry Pi 4"), types.stream().map(ResourceType::getTypeName).toList());
        assertEquals(List.of("Google LLC.", "Intel Corporation", "Raspberry Pi Foundation"), types.stream().map(ResourceType::getManufacturerName).toList());
        assertEquals(List.of(uiDevice), types.get(0).getResourceInstanceIds());
        assertEquals(List.of(nuc), types.get(1).getResourceInstanceIds());
        assertEquals(List.of(raspi1, raspi2), types.get(2).getResourceInstanceIds());
    }

    @Test
    void manyNameplatesAreReadAsListAndMissingOnesOneByOne() {
        var ids = Stream.generate(UUID::randomUUID).limit(ResourceTypesManager.MAX_SINGLE_READS + 2L).toList();
        var nameplates = ids.stream().map(id -> nameplateV3(id, "Intel Corporation", productType("NUC"))).toList();
        var last = nameplates.get(nameplates.size() - 1);
        when(aasRepository.streamAllShells()).thenReturn(nameplates.stream().map(n -> shellReferencing(n)));
        when(submodelRegistry.streamAllSubmodelDescriptors()).thenReturn(nameplates.stream().map(ResourceTypesManagerTest::descriptor));
        when(submodelRepository.streamAllSubmodels(any(), anyInt())).thenAnswer(i -> Stream.empty());
        when(submodelRepository.streamAllSubmodels(argThat(filter -> filter != null
                && IDTASubmodelTemplates.NAMEPLATE_V3_SUBMODEL_SEMANTIC_ID.equals(filter.semanticId())), anyInt()))
                .thenAnswer(i -> nameplates.stream().limit(nameplates.size() - 1L));
        when(submodelRepository.findSubmodel(last.getId())).thenReturn(Optional.of(last));

        var types = manager().getResourceTypes();

        assertEquals(1, types.size());
        assertEquals(ids, types.iterator().next().getResourceInstanceIds());
        verify(submodelRepository, times(1)).findSubmodel(any());
        verify(submodelRegistry, never()).findSubmodelDescriptor(any());
    }

    @Test
    void valueOfPrefersEnglishAndAcceptsPropertiesAndMultiLanguageProperties() {
        assertEquals(Optional.of("x"), ResourceTypesManager.valueOf(new DefaultProperty.Builder().idShort("p").value(" x ").build()));
        assertEquals(Optional.empty(), ResourceTypesManager.valueOf(new DefaultProperty.Builder().idShort("p").value(" ").build()));
        var mlp = new DefaultMultiLanguageProperty.Builder().idShort("m").value(List.of(
                new DefaultLangStringTextType.Builder().language("de").text("Deutsch").build(),
                new DefaultLangStringTextType.Builder().language("en-US").text("English").build())).build();
        assertEquals(Optional.of("English"), ResourceTypesManager.valueOf(mlp));
        assertEquals(Optional.of("Raspberry Pi Foundation"),
                ResourceTypesManager.valueOf(mlp("ManufacturerName", "de", "Raspberry Pi Foundation")));
    }

    private static Submodel nameplateV2(UUID resourceId, String manufacturer, String productType) {
        return nameplate(resourceId, IDTASubmodelTemplates.NAMEPLATE_V2_SUBMODEL_SEMANTIC_ID,
                mlp("ManufacturerName", "de", manufacturer), mlp("ManufacturerProductType", "en", productType));
    }

    private static Submodel nameplateV3(UUID resourceId, String manufacturer, SubmodelElement product) {
        return nameplate(resourceId, IDTASubmodelTemplates.NAMEPLATE_V3_SUBMODEL_SEMANTIC_ID,
                mlp("ManufacturerName", "en", manufacturer), product);
    }

    private static Submodel nameplate(UUID resourceId, String semanticId, SubmodelElement... elements) {
        return new DefaultSubmodel.Builder()
                .id("Nameplate-" + resourceId)
                .idShort("Nameplate")
                .semanticId(new DefaultReference.Builder().type(ReferenceTypes.EXTERNAL_REFERENCE)
                        .keys(new DefaultKey.Builder().type(KeyTypes.GLOBAL_REFERENCE).value(semanticId).build()).build())
                .submodelElements(List.of(elements))
                .build();
    }

    private static SubmodelElement productType(String value) {
        return new DefaultProperty.Builder().idShort("ManufacturerProductType").value(value).build();
    }

    private static SubmodelElement mlp(String idShort, String language, String text) {
        return new DefaultMultiLanguageProperty.Builder().idShort(idShort)
                .value(List.of(new DefaultLangStringTextType.Builder().language(language).text(text).build())).build();
    }

    private static DefaultAssetAdministrationShell shellReferencing(Submodel nameplate) {
        var resourceId = nameplate.getId().substring("Nameplate-".length());
        return new DefaultAssetAdministrationShell.Builder()
                .id("Resource_" + resourceId)
                .submodels(List.of(new DefaultReference.Builder().type(ReferenceTypes.MODEL_REFERENCE)
                        .keys(new DefaultKey.Builder().type(KeyTypes.SUBMODEL).value(nameplate.getId()).build()).build()))
                .build();
    }

    private static SubmodelDescriptor descriptor(Submodel submodel) {
        return new DefaultSubmodelDescriptor.Builder()
                .id(submodel.getId())
                .idShort(submodel.getIdShort())
                .semanticId(submodel.getSemanticId())
                .endpoints(new DefaultEndpoint.Builder()._interface("SUBMODEL-3.0")
                        .protocolInformation(new DefaultProtocolInformation.Builder()
                                .href(EXTERNAL_REPOSITORY_URL + "/submodels/encoded-" + submodel.getId()).build())
                        .build())
                .build();
    }
}
