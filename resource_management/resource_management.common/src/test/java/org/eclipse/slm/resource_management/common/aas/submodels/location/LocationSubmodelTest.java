package org.eclipse.slm.resource_management.common.aas.submodels.location;

import org.eclipse.digitaltwin.aas4j.v3.model.AssetAdministrationShell;
import org.eclipse.digitaltwin.aas4j.v3.model.Entity;
import org.eclipse.digitaltwin.aas4j.v3.model.EntityType;
import org.eclipse.digitaltwin.aas4j.v3.model.Key;
import org.eclipse.digitaltwin.aas4j.v3.model.KeyTypes;
import org.eclipse.digitaltwin.aas4j.v3.model.Property;
import org.eclipse.digitaltwin.aas4j.v3.model.Reference;
import org.eclipse.digitaltwin.aas4j.v3.model.ReferenceTypes;
import org.eclipse.digitaltwin.aas4j.v3.model.RelationshipElement;
import org.eclipse.digitaltwin.aas4j.v3.model.SubmodelDescriptor;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultAssetAdministrationShell;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultKey;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultReference;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultSubmodelDescriptor;
import org.eclipse.slm.aas.clients.shellrepository.AasRepositoryClient;
import org.eclipse.slm.aas.clients.shellservice.AasServiceClient;
import org.eclipse.slm.aas.clients.submodelregistry.SubmodelRegistryClient;
import org.eclipse.slm.aas.core.version.ApiVersion;
import org.eclipse.slm.aas.server.core.endpoint.AasEndpoint;
import org.eclipse.slm.aas.server.core.provider.RequestContext;
import org.eclipse.slm.resource_management.common.aas.ResourceAccess;
import org.eclipse.slm.resource_management.common.location.Location;
import org.eclipse.slm.resource_management.common.location.LocationHandler;
import org.eclipse.slm.resource_management.common.location.LocationLevel;
import org.eclipse.slm.resource_management.common.resources.BasicResource;
import org.eclipse.slm.resource_management.common.resources.ResourceJpaRepository;
import org.eclipse.slm.resource_management.common.resources.ResourceLocationsChangedEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.net.URI;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class LocationSubmodelTest {

    private static final RequestContext CONTEXT = RequestContext.of(ApiVersion.V3_0);

    private final Location site = new Location(UUID.randomUUID(), "Plant 1", null, LocationLevel.SITE);
    private final Location hall = new Location(UUID.randomUUID(), "Hall A", site.getId(), null);
    private final BasicResource resource = new BasicResource(UUID.randomUUID());
    private final String submodelId = "LocationHierarchy-" + resource.getId();
    private final String shellId = "Resource_" + resource.getId();

    private final ResourceAccess access = mock(ResourceAccess.class);
    private final ResourceJpaRepository resources = mock(ResourceJpaRepository.class);
    private final LocationHandler locations = mock(LocationHandler.class);
    private final SubmodelRegistryClient registry = mock(SubmodelRegistryClient.class);
    private final AasRepositoryClient shells = mock(AasRepositoryClient.class);
    private final AasServiceClient shell = mock(AasServiceClient.class);
    private final LocationSubmodelProvider provider = new LocationSubmodelProvider(access, resources, locations);
    private LocationSubmodelPublication publication;

    @BeforeEach
    void setUp() {
        resource.setAssetId("urn:asset:1");
        resource.setLocationId(hall.getId());
        when(resources.findById(resource.getId())).thenReturn(Optional.of(resource));
        when(resources.findAll()).thenReturn(List.of(resource));
        when(locations.getPath(hall.getId())).thenReturn(List.of(hall, site));
        when(access.mayReadAas(resource.getId())).thenReturn(true);
        when(shells.shell(anyString())).thenReturn(shell);
        var endpoint = AasEndpoint.builder("/resources").apiVersion(ApiVersion.V3_0).submodels(provider).build();
        publication = new LocationSubmodelPublication(resources, endpoint, registry, shells,
                URI.create("https://slm.example:443/resource-management"));
    }

    // region Content

    @Test
    void followsTheTemplateWithTheDeviceAsEntryNode() {
        var submodel = LocationSubmodel.build(resource, List.of(hall, site));

        assertThat(submodel.getId()).isEqualTo(submodelId);
        assertReference(submodel.getSemanticId(), ReferenceTypes.MODEL_REFERENCE, KeyTypes.SUBMODEL,
                "https://admin-shell.io/idta/HierarchicalStructures/1/1/Submodel");
        assertThat(submodel.getSubmodelElements()).extracting(e -> e.getIdShort()).containsExactly("EntryNode", "ArcheType");
        var archeType = (Property) submodel.getSubmodelElements().get(1);
        assertThat(archeType.getValue()).isEqualTo("OneUp");
        assertGlobal(archeType.getSemanticId(), "ArcheType/1/0");

        var entryNode = (Entity) submodel.getSubmodelElements().get(0);
        assertThat(entryNode.getEntityType()).isEqualTo(EntityType.SELF_MANAGED_ENTITY);
        assertThat(entryNode.getGlobalAssetId()).isEqualTo("urn:asset:1");
        assertGlobal(entryNode.getSemanticId(), "EntryNode/1/0");
        var hallNode = assertPartOf(entryNode, "Hall A", "EntryNode");
        var siteNode = assertPartOf(hallNode, "Plant 1", "EntryNode", "Node");
        assertThat(siteNode.getStatements()).isEmpty();
        assertThat(hallNode.getExtensions()).extracting(e -> e.getName() + "=" + e.getValue())
                .containsExactly("SlmLocationId=" + hall.getId());
        assertThat(siteNode.getExtensions()).extracting(e -> e.getName() + "=" + e.getValue())
                .containsExactly("SlmLocationId=" + site.getId(), "SlmLocationLevel=SITE");
    }

    private Entity assertPartOf(Entity child, String name, String... path) {
        assertThat(child.getStatements()).extracting(e -> e.getIdShort()).containsExactly("Node", "IsPartOf");
        var node = (Entity) child.getStatements().get(0);
        assertThat(node.getEntityType()).isEqualTo(EntityType.CO_MANAGED_ENTITY);
        assertThat(node.getGlobalAssetId()).isNull();
        assertThat(node.getDisplayName().get(0).getText()).isEqualTo(name);
        assertGlobal(node.getSemanticId(), "Node/1/0");
        var isPartOf = (RelationshipElement) child.getStatements().get(1);
        assertGlobal(isPartOf.getSemanticId(), "IsPartOf/1/0");
        var childPath = Stream.concat(Stream.of(submodelId), Stream.of(path)).toList();
        assertThat(isPartOf.getFirst().getKeys()).extracting(Key::getValue).containsExactlyElementsOf(childPath);
        assertThat(isPartOf.getSecond().getKeys()).extracting(Key::getValue)
                .containsExactlyElementsOf(Stream.concat(childPath.stream(), Stream.of("Node")).toList());
        return node;
    }

    private static void assertGlobal(Reference reference, String path) {
        assertReference(reference, ReferenceTypes.EXTERNAL_REFERENCE, KeyTypes.GLOBAL_REFERENCE,
                "https://admin-shell.io/idta/HierarchicalStructures/" + path);
    }

    private static void assertReference(Reference reference, ReferenceTypes type, KeyTypes keyType, String value) {
        assertThat(reference.getType()).isEqualTo(type);
        assertThat(reference.getKeys()).singleElement().satisfies(key -> {
            assertThat(key.getType()).isEqualTo(keyType);
            assertThat(key.getValue()).isEqualTo(value);
        });
    }

    @Test
    void isServedOnlyToReadersAndOnlyWithLocation() {
        assertThat(provider.getSubmodel(submodelId, CONTEXT)).isPresent();
        assertThat(provider.submodelIdsOf(shellId, CONTEXT)).containsExactly(submodelId);

        when(access.mayReadAas(resource.getId())).thenReturn(false);
        assertThat(provider.getSubmodel(submodelId, CONTEXT)).isEmpty();

        when(access.mayReadAas(resource.getId())).thenReturn(true);
        resource.setLocationId(null);
        assertThat(provider.getSubmodel(submodelId, CONTEXT)).isEmpty();
        assertThat(provider.submodelIdsOf(shellId, CONTEXT)).isEmpty();
    }

    // endregion

    // region Publication

    @Test
    void isRegisteredWithLocationAndDeregisteredWithout() throws Exception {
        publication.onLocationsChanged(new ResourceLocationsChangedEvent(List.of(resource.getId())));
        publication.awaitIdle();

        var descriptor = ArgumentCaptor.forClass(SubmodelDescriptor.class);
        verify(registry).upsertSubmodelDescriptor(descriptor.capture());
        assertThat(descriptor.getValue().getId()).isEqualTo(submodelId);
        assertThat(descriptor.getValue().getEndpoints().get(0).getProtocolInformation().getHref())
                .startsWith("https://slm.example:443/resource-management/resources/submodels/");
        verify(shell).postSubmodelReference(any(Reference.class));

        resource.setLocationId(null);
        when(shells.findShell(shellId)).thenReturn(Optional.of(shellWithReference()));
        publication.onLocationsChanged(new ResourceLocationsChangedEvent(List.of(resource.getId())));
        publication.awaitIdle();

        verify(registry).deleteSubmodelDescriptor(submodelId);
        verify(shell).deleteSubmodelReference(submodelId);
    }

    @Test
    void startChangesOnlyWhatDiffers() {
        var descriptor = new DefaultSubmodelDescriptor();
        descriptor.setId(submodelId);
        when(registry.streamAllSubmodelDescriptors()).thenAnswer(i -> Stream.of(descriptor));
        when(shells.streamAllShells()).thenAnswer(i -> Stream.of(shellWithReference()));

        publication.reconcile();
        verify(registry, never()).upsertSubmodelDescriptor(any());

        // Its shell is created later, which triggers another run
        when(shells.streamAllShells()).thenAnswer(i -> Stream.empty());
        publication.reconcile();
        verify(registry, never()).upsertSubmodelDescriptor(any());

        when(shells.streamAllShells()).thenAnswer(i -> Stream.of(new DefaultAssetAdministrationShell.Builder().id(shellId).build()));
        publication.reconcile();
        verify(registry).upsertSubmodelDescriptor(any());
    }

    private AssetAdministrationShell shellWithReference() {
        return new DefaultAssetAdministrationShell.Builder().id(shellId)
                .submodels(new DefaultReference.Builder().type(ReferenceTypes.MODEL_REFERENCE)
                        .keys(new DefaultKey.Builder().type(KeyTypes.SUBMODEL).value(submodelId).build()).build())
                .build();
    }

    // endregion
}
