package org.eclipse.slm.resource_management.common.target_runtime;

import org.eclipse.digitaltwin.aas4j.v3.model.AasSubmodelElements;
import org.eclipse.digitaltwin.aas4j.v3.model.DataTypeDefXsd;
import org.eclipse.digitaltwin.aas4j.v3.model.SubmodelElement;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultProperty;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultSubmodel;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultSubmodelElementCollection;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultSubmodelElementList;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class TargetRuntimeSubmodelTest {

    private static final UUID RESOURCE = UUID.fromString("7b0b8b1e-1111-4a2b-9c3d-000000000001");

    private static SubmodelElement property(String idShort, String value) {
        return new DefaultProperty.Builder().idShort(idShort).valueType(DataTypeDefXsd.STRING).value(value).build();
    }

    private static SubmodelElement interpreter(String path, String version) {
        return new DefaultSubmodelElementCollection.Builder()
                .value(List.of(property("path", path), property("version", version))).build();
    }

    /** As written by convert_to_sm of the probe (python_versions keeps only one entry there, it is not read). */
    private static DefaultSubmodel probeResult(List<SubmodelElement> interpreters) {
        var elements = new ArrayList<SubmodelElement>(List.of(
                property("os_id", "debian"),
                property("os_version_id", "9"),
                property("os_pretty_name", "Raspbian GNU/Linux 9 (stretch)"),
                property("architecture", "armv7l"),
                property("init_system", "systemd"),
                property("systemd_version", "232")));
        elements.add(new DefaultSubmodelElementList.Builder().idShort("python_interpreters")
                .typeValueListElement(AasSubmodelElements.SUBMODEL_ELEMENT_COLLECTION).value(interpreters).build());
        elements.add(new DefaultSubmodelElementList.Builder().idShort("python_versions")
                .typeValueListElement(AasSubmodelElements.PROPERTY)
                .value(List.of(new DefaultProperty.Builder().valueType(DataTypeDefXsd.STRING).value("2.7").build()))
                .build());
        var submodel = TargetRuntimeSubmodel.build(new TargetRuntime(RESOURCE, List.of(), null, null, null, null, null,
                null, null));
        return new DefaultSubmodel.Builder().id(submodel.getId()).idShort(submodel.getIdShort())
                .semanticId(submodel.getSemanticId()).submodelElements(elements).build();
    }

    @Test
    void parsesTheProbeResult() {
        var submodel = probeResult(List.of(interpreter("/usr/bin/python", "2.7.13"),
                interpreter("/usr/bin/python3", "3.5.3"), interpreter("/usr/bin/python3.5", "3.5.3")));
        var at = Instant.parse("2026-12-21T10:00:00Z");

        var runtime = TargetRuntimeSubmodel.parse(RESOURCE, submodel, at);

        assertThat(TargetRuntimeSubmodel.isTargetRuntime(submodel)).isTrue();
        assertThat(runtime.resourceId()).isEqualTo(RESOURCE);
        assertThat(runtime.pythonInterpreters()).containsExactly(
                new TargetRuntime.PythonInterpreter("/usr/bin/python", "2.7.13"),
                new TargetRuntime.PythonInterpreter("/usr/bin/python3", "3.5.3"),
                new TargetRuntime.PythonInterpreter("/usr/bin/python3.5", "3.5.3"));
        assertThat(runtime.pythonVersions()).containsExactly("2.7.13", "3.5.3");
        assertThat(runtime.osId()).isEqualTo("debian");
        assertThat(runtime.osVersionId()).isEqualTo("9");
        assertThat(runtime.osPrettyName()).isEqualTo("Raspbian GNU/Linux 9 (stretch)");
        assertThat(runtime.architecture()).isEqualTo("armv7l");
        assertThat(runtime.initSystem()).isEqualTo("systemd");
        assertThat(runtime.systemdVersion()).isEqualTo("232");
        assertThat(runtime.probedAt()).isEqualTo(at);
    }

    @Test
    void ignoresInterpretersWithoutValidVersionAndMissingFacts() {
        var submodel = new DefaultSubmodel.Builder().id(TargetRuntimeSubmodel.submodelIdOf(RESOURCE))
                .idShort(TargetRuntimeSubmodel.ID_SHORT)
                .submodelElements(List.of(
                        property("init_system", " "),
                        new DefaultSubmodelElementList.Builder().idShort("python_interpreters")
                                .value(List.of(interpreter("/usr/bin/python3", "3.11.2"),
                                        interpreter("/opt/broken", "Python 3"),
                                        interpreter("/opt/empty", "")))
                                .build()))
                .build();

        var runtime = TargetRuntimeSubmodel.parse(RESOURCE, submodel, null);

        assertThat(TargetRuntimeSubmodel.isTargetRuntime(submodel)).isFalse();
        assertThat(runtime.pythonVersions()).containsExactly("3.11.2");
        assertThat(runtime.initSystem()).isNull();
        assertThat(runtime.osId()).isNull();
        assertThat(runtime.facts()).isEmpty();
    }

    @Test
    void limitsTheNumberOfInterpreters() {
        var many = new ArrayList<SubmodelElement>();
        for (int i = 0; i < TargetRuntimeSubmodel.MAX_INTERPRETERS + 10; i++) {
            many.add(interpreter("/p" + i, "3." + i));
        }
        var runtime = TargetRuntimeSubmodel.parse(RESOURCE, probeResult(many), null);
        assertThat(runtime.pythonInterpreters()).hasSize(TargetRuntimeSubmodel.MAX_INTERPRETERS);
    }

    @Test
    void buildAndParseRoundTrip() {
        var at = Instant.parse("2026-12-21T10:00:00Z");
        var runtime = new TargetRuntime(RESOURCE, List.of(new TargetRuntime.PythonInterpreter("/usr/bin/python3",
                "3.13.1")), "ubuntu", "26.04", "Ubuntu 26.04 LTS", "x86_64", "systemd", "258", at);

        var submodel = TargetRuntimeSubmodel.build(runtime);

        assertThat(submodel.getId()).isEqualTo("TargetRuntime-" + RESOURCE);
        assertThat(submodel.getIdShort()).isEqualTo("TargetRuntime");
        assertThat(TargetRuntimeSubmodel.isTargetRuntime(submodel)).isTrue();
        assertThat(TargetRuntimeSubmodel.parse(RESOURCE, submodel, at)).isEqualTo(runtime);
    }
}
