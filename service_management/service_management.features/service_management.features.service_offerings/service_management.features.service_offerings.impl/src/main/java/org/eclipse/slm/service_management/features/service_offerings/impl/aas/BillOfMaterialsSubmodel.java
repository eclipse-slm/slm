package org.eclipse.slm.service_management.features.service_offerings.impl.aas;

import org.eclipse.digitaltwin.aas4j.v3.model.AasSubmodelElements;
import org.eclipse.digitaltwin.aas4j.v3.model.DataTypeDefXsd;
import org.eclipse.digitaltwin.aas4j.v3.model.KeyTypes;
import org.eclipse.digitaltwin.aas4j.v3.model.Reference;
import org.eclipse.digitaltwin.aas4j.v3.model.ReferenceTypes;
import org.eclipse.digitaltwin.aas4j.v3.model.SubmodelElement;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultFile;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultKey;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultProperty;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultReference;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultSubmodel;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultSubmodelElementCollection;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultSubmodelElementList;
import org.eclipse.slm.aas.model.SubmodelUtils;
import org.eclipse.slm.service_management.features.service_offerings.impl.bom.CycloneDxBom;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Bill of materials of a service offering version (id {@code BillOfMaterials-<version id>}): a reference to the full
 * CycloneDX document and its components with the key data, for machine learning models also the main model card fields.
 *
 * <p>There is no released IDTA submodel template for software bills of materials yet, so the semantic ids are SLM
 * ones (like the Requirements submodel).
 *
 * <p>Shows at most a configured number of components ({@code service-management.bill-of-materials.aas.max-components});
 * {@code ComponentCount} is the number of all components of the BOM, {@code ComponentsTruncated} tells whether
 * {@code Components} lacks some of them (the full document is behind {@code BillOfMaterialsFile}).
 */
public class BillOfMaterialsSubmodel extends DefaultSubmodel {

    public static final String SUBMODEL_ID_PREFIX = "BillOfMaterials";

    public static final String SEMANTIC_ID_VALUE = "https://eclipse.dev/slm/aas/sm/BillOfMaterials";

    public static final Reference SEMANTIC_ID = new DefaultReference.Builder().type(ReferenceTypes.MODEL_REFERENCE).keys(
            new DefaultKey.Builder()
                    .type(KeyTypes.CONCEPT_DESCRIPTION)
                    .value(SEMANTIC_ID_VALUE).build()).build();

    /**
     * @param serviceOfferingVersionId version with a bill of materials
     * @param bom                      summary of the bill of materials, see {@link CycloneDxBom#summary(int)}
     * @param billOfMaterialsUrl       URL the full bill of materials can be downloaded from
     */
    public BillOfMaterialsSubmodel(UUID serviceOfferingVersionId, CycloneDxBom.Summary bom, String billOfMaterialsUrl) {
        super();

        this.id = getSubmodelIdForServiceOfferingVersionId(serviceOfferingVersionId);
        this.idShort = SUBMODEL_ID_PREFIX;
        this.setSemanticId(SEMANTIC_ID);

        var elements = new ArrayList<SubmodelElement>();
        elements.add(new DefaultFile.Builder()
                .idShort("BillOfMaterialsFile")
                .semanticId(semanticId("BillOfMaterialsFile"))
                .contentType(CycloneDxBom.MEDIA_TYPE)
                .value(billOfMaterialsUrl)
                .build());
        addProperty(elements, "Format", CycloneDxBom.BOM_FORMAT);
        addProperty(elements, "SpecVersion", bom.specVersion());
        addProperty(elements, "SerialNumber", bom.serialNumber());
        addProperty(elements, "BomVersion", bom.version());
        addProperty(elements, "Timestamp", bom.timestamp());
        addProperty(elements, "SubjectName", bom.subjectName());
        addProperty(elements, "SubjectVersion", bom.subjectVersion());
        elements.add(typedProperty("ComponentCount", DataTypeDefXsd.INT, String.valueOf(bom.componentCount())));
        elements.add(typedProperty("ComponentsTruncated", DataTypeDefXsd.BOOLEAN, String.valueOf(bom.isTruncated())));

        var components = new ArrayList<SubmodelElement>();
        for (var component : bom.components()) {
            components.add(componentCollection(component));
        }
        elements.add(new DefaultSubmodelElementList.Builder()
                .idShort("Components")
                .semanticId(semanticId("Components"))
                .orderRelevant(true)
                .typeValueListElement(AasSubmodelElements.SUBMODEL_ELEMENT_COLLECTION)
                .semanticIdListElement(semanticId("Components/Component"))
                .value(components)
                .build());

        this.setSubmodelElements(elements);
    }

    /** Collection of a component; elements of a list have no idShort (AASd-120) */
    private static SubmodelElement componentCollection(CycloneDxBom.Component component) {
        var elements = new ArrayList<SubmodelElement>();
        addProperty(elements, "Name", component.name());
        addProperty(elements, "Version", component.version());
        addProperty(elements, "Type", component.type());
        addProperty(elements, "Group", component.group());
        addProperty(elements, "Purl", component.purl());
        addProperty(elements, "BomRef", component.bomRef());
        addProperty(elements, "Sha256", component.sha256());
        if (!component.licenses().isEmpty()) {
            addProperty(elements, "Licenses", String.join(", ", component.licenses()));
        }
        var modelCard = component.modelCard();
        if (modelCard != null) {
            var modelCardElements = new ArrayList<SubmodelElement>();
            addProperty(modelCardElements, "Task", modelCard.task());
            addProperty(modelCardElements, "ArchitectureFamily", modelCard.architectureFamily());
            addProperty(modelCardElements, "ModelArchitecture", modelCard.modelArchitecture());
            addProperty(modelCardElements, "Approach", modelCard.approach());
            addProperty(modelCardElements, "Quantization", modelCard.quantization());
            if (!modelCard.datasets().isEmpty()) {
                addProperty(modelCardElements, "Datasets", String.join(", ", modelCard.datasets()));
            }
            elements.add(new DefaultSubmodelElementCollection.Builder()
                    .idShort("ModelCard")
                    .semanticId(semanticId("Components/Component/ModelCard"))
                    .value(modelCardElements)
                    .build());
        }
        return new DefaultSubmodelElementCollection.Builder()
                .semanticId(semanticId("Components/Component"))
                .value(elements)
                .build();
    }

    private static void addProperty(List<SubmodelElement> elements, String idShort, String value) {
        if (value == null) {
            return;
        }
        elements.add(typedProperty(idShort, DataTypeDefXsd.STRING, value));
    }

    private static SubmodelElement typedProperty(String idShort, DataTypeDefXsd valueType, String value) {
        return new DefaultProperty.Builder()
                .idShort(idShort)
                .valueType(valueType)
                .semanticId(semanticId(idShort))
                .value(value)
                .build();
    }

    private static Reference semanticId(String path) {
        return SubmodelUtils.generateSemanticId(SEMANTIC_ID_VALUE + "/" + path);
    }

    public static String getSubmodelIdForServiceOfferingVersionId(UUID serviceOfferingVersionId) {
        return SUBMODEL_ID_PREFIX + "-" + serviceOfferingVersionId;
    }

}
