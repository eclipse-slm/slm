package org.eclipse.slm.resource_management.common.target_runtime;

import org.eclipse.digitaltwin.aas4j.v3.model.AasSubmodelElements;
import org.eclipse.digitaltwin.aas4j.v3.model.DataTypeDefXsd;
import org.eclipse.digitaltwin.aas4j.v3.model.KeyTypes;
import org.eclipse.digitaltwin.aas4j.v3.model.Property;
import org.eclipse.digitaltwin.aas4j.v3.model.Reference;
import org.eclipse.digitaltwin.aas4j.v3.model.ReferenceTypes;
import org.eclipse.digitaltwin.aas4j.v3.model.Submodel;
import org.eclipse.digitaltwin.aas4j.v3.model.SubmodelElement;
import org.eclipse.digitaltwin.aas4j.v3.model.SubmodelElementCollection;
import org.eclipse.digitaltwin.aas4j.v3.model.SubmodelElementList;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultKey;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultProperty;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultReference;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultSubmodel;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultSubmodelElementCollection;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultSubmodelElementList;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * The submodel {@code TargetRuntime} (id {@code TargetRuntime-<resource id>}): reads it from the result of the target
 * runtime probe and builds it from a stored {@link TargetRuntime}. Layout (as written by {@code convert_to_sm} of the
 * probe playbook): properties {@code os_id}, {@code os_version_id}, {@code os_pretty_name}, {@code architecture},
 * {@code init_system}, {@code systemd_version} and the list {@code python_interpreters} of collections with the
 * properties {@code path} and {@code version}.
 */
public final class TargetRuntimeSubmodel {

    public static final String ID_SHORT = "TargetRuntime";
    public static final String ID_PREFIX = ID_SHORT + "-";
    public static final String SEMANTIC_ID = "https://eclipse-slm.github.io/semantics/target-runtime/1";

    static final String PYTHON_INTERPRETERS = "python_interpreters";

    /** Upper bound of interpreters taken from a probe result. */
    static final int MAX_INTERPRETERS = 64;
    /** Upper bound of the length of a stored value. */
    static final int MAX_VALUE_LENGTH = 255;

    private TargetRuntimeSubmodel() {
    }

    public static String submodelIdOf(UUID resourceId) {
        return ID_PREFIX + resourceId;
    }

    /** True if the submodel is a target runtime (by its semantic id, the contract of the probe). */
    public static boolean isTargetRuntime(Submodel submodel) {
        var semanticId = submodel.getSemanticId();
        if (semanticId == null || semanticId.getKeys() == null) {
            return false;
        }
        return semanticId.getKeys().stream().anyMatch(key -> SEMANTIC_ID.equals(key.getValue()));
    }

    /** The target runtime the submodel describes; unknown elements are ignored, missing ones stay null. */
    public static TargetRuntime parse(UUID resourceId, Submodel submodel, Instant probedAt) {
        var elements = submodel.getSubmodelElements() == null ? List.<SubmodelElement>of() : submodel.getSubmodelElements();
        var interpreters = new ArrayList<TargetRuntime.PythonInterpreter>();
        for (var element : elements) {
            if (!PYTHON_INTERPRETERS.equals(element.getIdShort())) {
                continue;
            }
            for (var entry : children(element)) {
                if (interpreters.size() >= MAX_INTERPRETERS) {
                    break;
                }
                var path = value(children(entry), "path");
                var version = value(children(entry), "version");
                if (version != null && VersionRequirement.isVersion(version)) {
                    interpreters.add(new TargetRuntime.PythonInterpreter(path, version));
                }
            }
        }
        return new TargetRuntime(resourceId, interpreters, value(elements, "os_id"), value(elements, "os_version_id"),
                value(elements, "os_pretty_name"), value(elements, "architecture"), value(elements, "init_system"),
                value(elements, "systemd_version"), probedAt);
    }

    /** The submodel of a stored target runtime. */
    public static Submodel build(TargetRuntime runtime) {
        var elements = new ArrayList<SubmodelElement>();
        addProperty(elements, "os_id", runtime.osId());
        addProperty(elements, "os_version_id", runtime.osVersionId());
        addProperty(elements, "os_pretty_name", runtime.osPrettyName());
        addProperty(elements, "architecture", runtime.architecture());
        addProperty(elements, "init_system", runtime.initSystem());
        addProperty(elements, "systemd_version", runtime.systemdVersion());
        if (runtime.probedAt() != null) {
            elements.add(new DefaultProperty.Builder().idShort("probed_at").valueType(DataTypeDefXsd.DATE_TIME)
                    .value(runtime.probedAt().toString()).build());
        }
        var interpreters = new ArrayList<SubmodelElement>();
        for (var interpreter : runtime.pythonInterpreters()) {
            var values = new ArrayList<SubmodelElement>();
            addProperty(values, "path", interpreter.path());
            addProperty(values, "version", interpreter.version());
            interpreters.add(new DefaultSubmodelElementCollection.Builder().value(values).build());
        }
        elements.add(new DefaultSubmodelElementList.Builder()
                .idShort(PYTHON_INTERPRETERS)
                .typeValueListElement(AasSubmodelElements.SUBMODEL_ELEMENT_COLLECTION)
                .value(interpreters)
                .build());
        var versions = new ArrayList<SubmodelElement>();
        for (var version : runtime.pythonVersions()) {
            versions.add(new DefaultProperty.Builder().valueType(DataTypeDefXsd.STRING).value(version).build());
        }
        elements.add(new DefaultSubmodelElementList.Builder()
                .idShort("python_versions")
                .typeValueListElement(AasSubmodelElements.PROPERTY)
                .valueTypeListElement(DataTypeDefXsd.STRING)
                .value(versions)
                .build());
        return new DefaultSubmodel.Builder()
                .id(submodelIdOf(runtime.resourceId()))
                .idShort(ID_SHORT)
                .semanticId(semanticId())
                .submodelElements(elements)
                .build();
    }

    private static Reference semanticId() {
        return new DefaultReference.Builder()
                .type(ReferenceTypes.EXTERNAL_REFERENCE)
                .keys(new DefaultKey.Builder().type(KeyTypes.GLOBAL_REFERENCE).value(SEMANTIC_ID).build())
                .build();
    }

    private static void addProperty(List<SubmodelElement> elements, String idShort, String value) {
        if (value != null && !value.isBlank()) {
            elements.add(new DefaultProperty.Builder().idShort(idShort).valueType(DataTypeDefXsd.STRING).value(value)
                    .build());
        }
    }

    private static List<SubmodelElement> children(SubmodelElement element) {
        if (element instanceof SubmodelElementList list && list.getValue() != null) {
            return list.getValue();
        }
        if (element instanceof SubmodelElementCollection collection && collection.getValue() != null) {
            return collection.getValue();
        }
        return List.of();
    }

    private static String value(List<SubmodelElement> elements, String idShort) {
        return elements.stream()
                .filter(e -> idShort.equals(e.getIdShort()) && e instanceof Property)
                .map(e -> ((Property) e).getValue())
                .filter(v -> v != null && !v.isBlank())
                .map(String::trim)
                .map(v -> v.length() > MAX_VALUE_LENGTH ? v.substring(0, MAX_VALUE_LENGTH) : v)
                .findFirst()
                .orElse(null);
    }

}
