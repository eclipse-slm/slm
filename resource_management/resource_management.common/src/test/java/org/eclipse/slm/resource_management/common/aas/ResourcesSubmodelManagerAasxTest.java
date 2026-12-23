package org.eclipse.slm.resource_management.common.aas;

import org.eclipse.digitaltwin.aas4j.v3.dataformat.aasx.AASXSerializer;
import org.eclipse.digitaltwin.aas4j.v3.model.Environment;
import org.eclipse.digitaltwin.aas4j.v3.model.Submodel;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultEnvironment;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultSubmodel;
import org.eclipse.slm.aas.clients.conceptdescriptionrepository.ConceptDescriptionRepositoryClient;
import org.eclipse.slm.aas.clients.conceptdescriptionrepository.ConceptDescriptionRepositoryClientFactory;
import org.eclipse.slm.aas.clients.shellregistry.AasRegistryClientFactory;
import org.eclipse.slm.aas.clients.shellrepository.AasRepositoryClientFactory;
import org.eclipse.slm.aas.clients.submodelregistry.SubmodelRegistryClientFactory;
import org.eclipse.slm.aas.clients.submodelrepository.SubmodelRepositoryClient;
import org.eclipse.slm.aas.clients.submodelrepository.SubmodelRepositoryClientFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * AASX files whose environment lacks a list (e.g. an empty {@code <conceptDescriptions />} element) must import
 * the rest of the environment instead of failing with a NullPointerException.
 */
class ResourcesSubmodelManagerAasxTest {

    private static final String SUBMODEL_ID = "urn:example:submodel:1";

    private SubmodelRepositoryClient submodelRepositoryClient;

    private ConceptDescriptionRepositoryClient conceptDescriptionRepositoryClient;

    private ResourcesSubmodelManager manager;

    private String aasId;

    private UUID resourceId;

    @BeforeEach
    void setUp() {
        var aasRegistryClientFactory = mock(AasRegistryClientFactory.class, RETURNS_DEEP_STUBS);
        var aasRepositoryClientFactory = mock(AasRepositoryClientFactory.class, RETURNS_DEEP_STUBS);
        var submodelRegistryClientFactory = mock(SubmodelRegistryClientFactory.class, RETURNS_DEEP_STUBS);
        var submodelRepositoryClientFactory = mock(SubmodelRepositoryClientFactory.class, RETURNS_DEEP_STUBS);
        var conceptDescriptionRepositoryClientFactory = mock(ConceptDescriptionRepositoryClientFactory.class, RETURNS_DEEP_STUBS);

        this.manager = new ResourcesSubmodelManager(aasRegistryClientFactory, aasRepositoryClientFactory,
                submodelRegistryClientFactory, submodelRepositoryClientFactory, conceptDescriptionRepositoryClientFactory,
                mock(org.springframework.context.ApplicationEventPublisher.class));
        this.submodelRepositoryClient = AasClientSupport.submodelRepositoryClient(submodelRepositoryClientFactory);
        this.conceptDescriptionRepositoryClient =
                AasClientSupport.conceptDescriptionRepositoryClient(conceptDescriptionRepositoryClientFactory);

        this.resourceId = UUID.randomUUID();
        this.aasId = ResourceAas.createAasIdFromResourceId(this.resourceId);
    }

    @Test
    void aasxWithEmptyConceptDescriptionsElementImportsSubmodels() throws Exception {
        var aasx = aasxWithEmptyConceptDescriptions();

        assertThatCode(() -> this.manager.addSubmodelsFromAASX(this.aasId, new ByteArrayInputStream(aasx)))
                .doesNotThrowAnyException();

        var captor = ArgumentCaptor.forClass(Submodel.class);
        verify(this.submodelRepositoryClient).upsertSubmodel(captor.capture());
        assertThat(captor.getValue().getId()).isEqualTo(SUBMODEL_ID + "-" + this.resourceId);
        verify(this.conceptDescriptionRepositoryClient, never()).upsertConceptDescription(any());
    }

    @Test
    void environmentWithoutListsIsANoOp() {
        var environment = new DefaultEnvironment();
        environment.setAssetAdministrationShells(null);
        environment.setSubmodels(null);
        environment.setConceptDescriptions(null);

        assertThatCode(() -> this.manager.addSubmodelsFromEnvironment(this.aasId, environment))
                .doesNotThrowAnyException();

        verify(this.submodelRepositoryClient, never()).upsertSubmodel(any());
        verify(this.conceptDescriptionRepositoryClient, never()).upsertConceptDescription(any());
    }

    @Test
    void exportedAasxCanBeImportedAgainWithTheSameSubmodelIds() throws Exception {
        var stored = new DefaultSubmodel.Builder().id(SUBMODEL_ID + "-" + this.resourceId).idShort("Example")
                .semanticId(new org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultReference.Builder()
                        .type(org.eclipse.digitaltwin.aas4j.v3.model.ReferenceTypes.EXTERNAL_REFERENCE)
                        .keys(new org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultKey.Builder()
                                .type(org.eclipse.digitaltwin.aas4j.v3.model.KeyTypes.GLOBAL_REFERENCE)
                                .value("urn:example:semantic").build()).build())
                .build();
        when(this.submodelRepositoryClient.findSubmodel(stored.getId())).thenReturn(java.util.Optional.of(stored));
        when(this.conceptDescriptionRepositoryClient.findConceptDescription("urn:example:semantic"))
                .thenReturn(java.util.Optional.of(new org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultConceptDescription
                        .Builder().id("urn:example:semantic").build()));
        var descriptor = new org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultSubmodelDescriptor.Builder()
                .id(stored.getId()).idShort("Example").build();

        var aasx = this.manager.exportAasx(this.resourceId, List.of(descriptor));
        this.manager.addSubmodelsFromAASX(this.aasId, new ByteArrayInputStream(aasx));

        var captor = ArgumentCaptor.forClass(Submodel.class);
        verify(this.submodelRepositoryClient).upsertSubmodel(captor.capture());
        assertThat(captor.getValue().getId()).isEqualTo(SUBMODEL_ID + "-" + this.resourceId);
        assertThat(captor.getValue().getIdShort()).isEqualTo("Example");
        var cdCaptor = ArgumentCaptor.forClass(org.eclipse.digitaltwin.aas4j.v3.model.ConceptDescription.class);
        verify(this.conceptDescriptionRepositoryClient).upsertConceptDescription(cdCaptor.capture());
        assertThat(cdCaptor.getValue().getId()).isEqualTo("urn:example:semantic");
    }

    @Test
    void exportSelectsByIdShortOrIdAndLeavesPlatformSubmodelsOutByDefault() {
        var own = descriptor("urn:own", "Own");
        var other = descriptor("urn:other", "Other");
        var platform = descriptor("urn:np", ResourcesSubmodelManager.PLATFORM_SUBMODEL_ID_SHORTS.iterator().next());
        var all = List.of(own, other, platform);

        assertThat(ResourcesSubmodelManager.selectForExport(all, null, null)).containsExactly(own, other);
        assertThat(ResourcesSubmodelManager.selectForExport(all, java.util.Set.of("Own"), null)).containsExactly(own);
        assertThat(ResourcesSubmodelManager.selectForExport(all, null, java.util.Set.of("urn:other")))
                .containsExactly(other);
        assertThat(ResourcesSubmodelManager.selectForExport(all, java.util.Set.of(platform.getIdShort()), null))
                .containsExactly(platform);
        assertThat(ResourcesSubmodelManager.selectForExport(all, java.util.Set.of("Missing"), null)).isEmpty();
    }

    private static org.eclipse.digitaltwin.aas4j.v3.model.SubmodelDescriptor descriptor(String id, String idShort) {
        return new org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultSubmodelDescriptor.Builder()
                .id(id).idShort(idShort).build();
    }

    /** An AASX with one submodel whose XML part contains an empty {@code <conceptDescriptions />} element. */
    private static byte[] aasxWithEmptyConceptDescriptions() throws Exception {
        Environment environment = new DefaultEnvironment.Builder()
                .submodels(new DefaultSubmodel.Builder().id(SUBMODEL_ID).idShort("Example").build())
                .build();
        var serialized = new ByteArrayOutputStream();
        new AASXSerializer().write(environment, List.of(), serialized);

        var patched = new ByteArrayOutputStream();
        var xmlPatched = false;
        try (var in = new ZipInputStream(new ByteArrayInputStream(serialized.toByteArray()));
             var out = new ZipOutputStream(patched)) {
            ZipEntry entry;
            while ((entry = in.getNextEntry()) != null) {
                var content = in.readAllBytes();
                if (entry.getName().endsWith(".xml") && !entry.getName().startsWith("[")
                        && new String(content, StandardCharsets.UTF_8).contains("<aas:environment")) {
                    var xml = new String(content, StandardCharsets.UTF_8)
                            .replaceAll("<aas:conceptDescriptions\\s*/>", "")
                            .replace("</aas:environment>", "<aas:conceptDescriptions /></aas:environment>");
                    content = xml.getBytes(StandardCharsets.UTF_8);
                    xmlPatched = true;
                }
                out.putNextEntry(new ZipEntry(entry.getName()));
                out.write(content);
                out.closeEntry();
            }
        }
        assertThat(xmlPatched).as("AAS XML part found in AASX").isTrue();
        return patched.toByteArray();
    }
}
