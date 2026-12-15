package org.eclipse.slm.service_management.features.service_offerings.impl.bom;

import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.BillOfMaterialsTooLargeException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.InvalidBillOfMaterialsException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Read access to a CycloneDX bill of materials (JSON format). Only checks what SLM needs: a JSON object with
 * {@code bomFormat} {@code CycloneDX} and a {@code specVersion}; no schema validation. ML-BOMs (CycloneDX 1.5+,
 * components of type {@code machine-learning-model} with a {@code modelCard}) are ordinary CycloneDX documents.
 */
public final class CycloneDxBom {

    public static final String BOM_FORMAT = "CycloneDX";

    /** Media type of CycloneDX JSON documents */
    public static final String MEDIA_TYPE = "application/vnd.cyclonedx+json";

    public static final String COMPONENT_TYPE_MACHINE_LEARNING_MODEL = "machine-learning-model";

    private static final JsonMapper JSON_MAPPER = JsonMapper.builder().build();

    /** Data of a model card of a machine learning model component, fields are null if not in the BOM. */
    public record ModelCard(String task, String architectureFamily, String modelArchitecture, String approach,
                            List<String> datasets, String quantization) {
    }

    /** A component of the BOM, fields are null (lists empty) if not in the BOM. */
    public record Component(String bomRef, String type, String group, String name, String version, String purl,
                            String sha256, List<String> licenses, ModelCard modelCard) {

        public boolean isMachineLearningModel() {
            return COMPONENT_TYPE_MACHINE_LEARNING_MODEL.equals(type);
        }
    }

    /**
     * What the BillOfMaterials submodel shows of a BOM: the header data and at most a given number of components.
     *
     * @param components     the first components (see {@link #components()}), at most the limit given to
     *                       {@link #summary(int)}
     * @param componentCount number of all components of the BOM; more than {@code components.size()} if truncated
     */
    public record Summary(String specVersion, String serialNumber, String version, String timestamp,
                          String subjectName, String subjectVersion, List<Component> components, int componentCount) {

        public boolean isTruncated() {
            return componentCount > components.size();
        }
    }

    private final JsonNode root;

    private CycloneDxBom(JsonNode root) {
        this.root = root;
    }

    /**
     * Parses and checks a CycloneDX JSON document.
     *
     * @throws InvalidBillOfMaterialsException if it is no JSON object, {@code bomFormat} is not {@code CycloneDX} or
     *                                         {@code specVersion} is missing
     */
    public static CycloneDxBom parse(String json) {
        if (json == null || json.isBlank()) {
            throw new InvalidBillOfMaterialsException("Bill of materials is empty");
        }
        JsonNode root;
        try {
            root = JSON_MAPPER.readTree(json);
        } catch (JacksonException e) {
            throw new InvalidBillOfMaterialsException("Bill of materials is no valid JSON: " + e.getOriginalMessage());
        }
        if (root == null || !root.isObject()) {
            throw new InvalidBillOfMaterialsException("Bill of materials is no JSON object");
        }
        var bomFormat = text(root.get("bomFormat"));
        if (!BOM_FORMAT.equals(bomFormat)) {
            throw new InvalidBillOfMaterialsException("Bill of materials must be a CycloneDX document (bomFormat '"
                    + BOM_FORMAT + "'), found bomFormat '" + bomFormat + "'");
        }
        var specVersion = text(root.get("specVersion"));
        if (specVersion == null || specVersion.isBlank()) {
            throw new InvalidBillOfMaterialsException("Bill of materials has no specVersion");
        }
        if (root.has("components") && !root.get("components").isArray()) {
            throw new InvalidBillOfMaterialsException("'components' of the bill of materials is no array");
        }
        return new CycloneDxBom(root);
    }

    /** Checks a CycloneDX JSON document, see {@link #parse(String)}. */
    public static void validate(String json) {
        parse(json);
    }

    /**
     * Checks the size (UTF-8 bytes) and the content of a CycloneDX JSON document, see {@link #parse(String)}.
     *
     * @throws BillOfMaterialsTooLargeException if it has more than {@code maxSizeInBytes} bytes
     * @throws InvalidBillOfMaterialsException  if it is no valid CycloneDX document
     */
    public static void validate(String json, long maxSizeInBytes) {
        checkSize(json, maxSizeInBytes);
        parse(json);
    }

    /**
     * @throws BillOfMaterialsTooLargeException if the document has more than {@code maxSizeInBytes} bytes (UTF-8)
     */
    public static void checkSize(String json, long maxSizeInBytes) {
        if (json == null) {
            return;
        }
        // Cheap upper bound first: a UTF-8 char takes at most 3 bytes per UTF-16 unit
        if ((long) json.length() * 3 <= maxSizeInBytes) {
            return;
        }
        var size = json.getBytes(StandardCharsets.UTF_8).length;
        if (size > maxSizeInBytes) {
            throw new BillOfMaterialsTooLargeException(size, maxSizeInBytes);
        }
    }

    public String specVersion() {
        return text(root.get("specVersion"));
    }

    public String serialNumber() {
        return text(root.get("serialNumber"));
    }

    /** Version of the BOM document (not of the software it describes) */
    public String version() {
        return text(root.get("version"));
    }

    public String timestamp() {
        return text(root.path("metadata").get("timestamp"));
    }

    /** Name of the component the BOM describes ({@code metadata.component}) */
    public String subjectName() {
        return text(root.path("metadata").path("component").get("name"));
    }

    /** Version of the component the BOM describes ({@code metadata.component}) */
    public String subjectVersion() {
        return text(root.path("metadata").path("component").get("version"));
    }

    /** All components, nested components (of e.g. a container image component) after their parent. */
    public List<Component> components() {
        var components = new ArrayList<Component>();
        collectComponents(root.get("components"), components, Integer.MAX_VALUE);
        return components;
    }

    /**
     * Header data and the first {@code maxComponents} components (in the order of {@link #components()}); the
     * other components are only counted.
     */
    public Summary summary(int maxComponents) {
        var components = new ArrayList<Component>();
        var count = collectComponents(root.get("components"), components, Math.max(0, maxComponents));
        return new Summary(specVersion(), serialNumber(), version(), timestamp(), subjectName(), subjectVersion(),
                Collections.unmodifiableList(components), count);
    }

    /** Adds the components up to {@code limit} entries in {@code result}, returns the number of all components */
    private static int collectComponents(JsonNode array, List<Component> result, int limit) {
        if (array == null || !array.isArray()) {
            return 0;
        }
        var count = 0;
        for (var node : array.values()) {
            if (!node.isObject()) {
                continue;
            }
            count++;
            if (result.size() < limit) {
                result.add(toComponent(node));
            }
            count += collectComponents(node.get("components"), result, limit);
        }
        return count;
    }

    private static Component toComponent(JsonNode node) {
        var type = text(node.get("type"));
        ModelCard modelCard = null;
        if (node.has("modelCard") && node.get("modelCard").isObject()) {
            modelCard = toModelCard(node.get("modelCard"), node);
        }
        return new Component(
                text(node.get("bom-ref")),
                type,
                text(node.get("group")),
                text(node.get("name")),
                text(node.get("version")),
                text(node.get("purl")),
                sha256(node.get("hashes")),
                licenses(node.get("licenses")),
                modelCard);
    }

    private static ModelCard toModelCard(JsonNode modelCard, JsonNode component) {
        var modelParameters = modelCard.path("modelParameters");
        var datasets = new ArrayList<String>();
        var datasetsNode = modelParameters.get("datasets");
        if (datasetsNode != null && datasetsNode.isArray()) {
            for (var dataset : datasetsNode.values()) {
                var name = text(dataset.get("name"));
                if (name == null) {
                    name = text(dataset.get("ref"));
                }
                if (name != null) {
                    datasets.add(name);
                }
            }
        }
        var quantization = quantization(modelCard.get("properties"));
        if (quantization == null) {
            quantization = quantization(component.get("properties"));
        }
        return new ModelCard(
                text(modelParameters.get("task")),
                text(modelParameters.get("architectureFamily")),
                text(modelParameters.get("modelArchitecture")),
                text(modelParameters.path("approach").get("type")),
                Collections.unmodifiableList(datasets),
                quantization);
    }

    /** Value of the first property whose name contains "quantization" (CycloneDX has no field for it). */
    private static String quantization(JsonNode properties) {
        if (properties == null || !properties.isArray()) {
            return null;
        }
        for (var property : properties.values()) {
            var name = text(property.get("name"));
            if (name != null && name.toLowerCase(Locale.ROOT).contains("quantization")) {
                return text(property.get("value"));
            }
        }
        return null;
    }

    private static String sha256(JsonNode hashes) {
        if (hashes == null || !hashes.isArray()) {
            return null;
        }
        for (var hash : hashes.values()) {
            var alg = text(hash.get("alg"));
            if (alg != null && alg.equalsIgnoreCase("SHA-256")) {
                return text(hash.get("content"));
            }
        }
        return null;
    }

    /** License ids, names or SPDX expressions of the {@code licenses} array of a component */
    private static List<String> licenses(JsonNode licenses) {
        var result = new ArrayList<String>();
        if (licenses == null || !licenses.isArray()) {
            return result;
        }
        for (var entry : licenses.values()) {
            var expression = text(entry.get("expression"));
            if (expression != null) {
                result.add(expression);
                continue;
            }
            var license = entry.path("license");
            var id = text(license.get("id"));
            var name = id != null ? id : text(license.get("name"));
            if (name != null) {
                result.add(name);
            }
        }
        return Collections.unmodifiableList(result);
    }

    private static String text(JsonNode node) {
        if (node == null || node.isNull() || !node.isValueNode()) {
            return null;
        }
        return node.asString();
    }
}
