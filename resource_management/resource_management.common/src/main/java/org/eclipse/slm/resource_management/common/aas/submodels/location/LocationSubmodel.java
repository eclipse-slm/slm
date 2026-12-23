package org.eclipse.slm.resource_management.common.aas.submodels.location;

import org.eclipse.digitaltwin.aas4j.v3.model.DataTypeDefXsd;
import org.eclipse.digitaltwin.aas4j.v3.model.EntityType;
import org.eclipse.digitaltwin.aas4j.v3.model.Extension;
import org.eclipse.digitaltwin.aas4j.v3.model.Key;
import org.eclipse.digitaltwin.aas4j.v3.model.KeyTypes;
import org.eclipse.digitaltwin.aas4j.v3.model.Reference;
import org.eclipse.digitaltwin.aas4j.v3.model.ReferenceTypes;
import org.eclipse.digitaltwin.aas4j.v3.model.Submodel;
import org.eclipse.digitaltwin.aas4j.v3.model.SubmodelElement;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultEntity;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultExtension;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultKey;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultLangStringNameType;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultProperty;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultReference;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultRelationshipElement;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultSubmodel;
import org.eclipse.slm.resource_management.common.location.Location;
import org.eclipse.slm.resource_management.common.resources.BasicResource;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Where a device stands, as submodel "Hierarchical Structures enabling Bills of Material" (IDTA 02011, version 1.1.2)
 * of the archetype {@code OneUp}: the entry node is the device, the node in it its location, the node in that one the
 * parent of the location and so on. {@code IsPartOf} relates each to the next. The locations are co-managed entities,
 * because they have no AAS of their own; their name is the display name of the node, id and level are extensions.
 */
public final class LocationSubmodel {

    /** The template leaves the idShort open; this one keeps it apart from a bill of materials of the device. */
    public static final String ID_SHORT = "LocationHierarchy";
    public static final String ID_PREFIX = ID_SHORT + "-";

    private static final String SEMANTICS = "https://admin-shell.io/idta/HierarchicalStructures/";

    /** As in the template 1.1.2: a model reference to a submodel. */
    public static final Reference SEMANTIC_ID = new DefaultReference.Builder()
            .type(ReferenceTypes.MODEL_REFERENCE)
            .keys(key(KeyTypes.SUBMODEL, SEMANTICS + "1/1/Submodel"))
            .build();

    static final String ENTRY_NODE = "EntryNode";
    static final String NODE = "Node";
    static final String IS_PART_OF = "IsPartOf";
    static final String ARCHE_TYPE = "ArcheType";
    static final String EXTENSION_LOCATION_ID = "SlmLocationId";
    static final String EXTENSION_LEVEL = "SlmLocationLevel";

    /** Limit of a display name in the AAS metamodel. */
    private static final int MAX_DISPLAY_NAME = 128;

    private LocationSubmodel() {
    }

    public static String submodelIdOf(UUID resourceId) {
        return ID_PREFIX + resourceId;
    }

    /** @param path the location of the resource and its ancestors, the location first; not empty */
    public static Submodel build(BasicResource resource, List<Location> path) {
        var submodelId = submodelIdOf(resource.getId());
        var assetId = resource.getAssetId() == null || resource.getAssetId().isEmpty()
                ? resource.getId().toString() : resource.getAssetId();   // as in ResourceAas
        var entryKeys = List.of(key(KeyTypes.SUBMODEL, submodelId), key(KeyTypes.ENTITY, ENTRY_NODE));
        var entryNode = new DefaultEntity.Builder()
                .idShort(ENTRY_NODE)
                .semanticId(semanticId("EntryNode/1/0"))
                .entityType(EntityType.SELF_MANAGED_ENTITY)
                .globalAssetId(assetId)
                .statements(partOf(entryKeys, path))
                .build();
        var archeType = new DefaultProperty.Builder()
                .idShort(ARCHE_TYPE)
                .semanticId(semanticId("ArcheType/1/0"))
                .valueType(DataTypeDefXsd.STRING)
                .value("OneUp")
                .build();
        return new DefaultSubmodel.Builder()
                .id(submodelId)
                .idShort(ID_SHORT)
                .semanticId(SEMANTIC_ID)
                .submodelElements(List.of(entryNode, archeType))
                .build();
    }

    /** The statements of an entity: the node of the first location and the relationship to it. */
    private static List<SubmodelElement> partOf(List<Key> entity, List<Location> path) {
        if (path.isEmpty()) {
            return List.of();
        }
        var location = path.get(0);
        var nodeKeys = new ArrayList<>(entity);
        nodeKeys.add(key(KeyTypes.ENTITY, NODE));
        var extensions = new ArrayList<Extension>();
        extensions.add(extension(EXTENSION_LOCATION_ID, location.getId().toString()));
        if (location.getLevel() != null) {
            extensions.add(extension(EXTENSION_LEVEL, location.getLevel().name()));
        }
        var name = location.getName().length() > MAX_DISPLAY_NAME
                ? location.getName().substring(0, MAX_DISPLAY_NAME) : location.getName();
        var node = new DefaultEntity.Builder()
                .idShort(NODE)
                .displayName(new DefaultLangStringNameType.Builder().language("en").text(name).build())
                .semanticId(semanticId("Node/1/0"))
                .entityType(EntityType.CO_MANAGED_ENTITY)
                .extensions(extensions)
                .statements(partOf(nodeKeys, path.subList(1, path.size())))
                .build();
        var isPartOf = new DefaultRelationshipElement.Builder()
                .idShort(IS_PART_OF)
                .semanticId(semanticId("IsPartOf/1/0"))
                .first(modelReference(entity))
                .second(modelReference(nodeKeys))
                .build();
        return List.of(node, isPartOf);
    }

    private static Extension extension(String name, String value) {
        return new DefaultExtension.Builder().name(name).valueType(DataTypeDefXsd.STRING).value(value).build();
    }

    private static Reference semanticId(String path) {
        return new DefaultReference.Builder()
                .type(ReferenceTypes.EXTERNAL_REFERENCE)
                .keys(key(KeyTypes.GLOBAL_REFERENCE, SEMANTICS + path))
                .build();
    }

    private static Reference modelReference(List<Key> keys) {
        return new DefaultReference.Builder().type(ReferenceTypes.MODEL_REFERENCE).keys(keys).build();
    }

    private static Key key(KeyTypes type, String value) {
        return new DefaultKey.Builder().type(type).value(value).build();
    }
}
