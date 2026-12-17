package org.eclipse.slm.service_management.features.service_offerings.impl.bom;

import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.BillOfMaterialsTooLargeException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.InvalidBillOfMaterialsException;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class CycloneDxBomTest {

    public static String mlBom() {
        try (var in = CycloneDxBomTest.class.getResourceAsStream("/bom/ml-bom.cdx.json")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void readsDocumentData() {
        var bom = CycloneDxBom.parse(mlBom());

        assertThat(bom.specVersion()).isEqualTo("1.6");
        assertThat(bom.serialNumber()).isEqualTo("urn:uuid:3e671687-395b-41f5-a30f-a58921a69b79");
        assertThat(bom.version()).isEqualTo("1");
        assertThat(bom.timestamp()).isEqualTo("2026-12-01T10:00:00Z");
        assertThat(bom.subjectName()).isEqualTo("example-agent");
        assertThat(bom.subjectVersion()).isEqualTo("2.1.0");
    }

    @Test
    void readsComponentsIncludingNestedOnes() {
        var components = CycloneDxBom.parse(mlBom()).components();

        assertThat(components).extracting(CycloneDxBom.Component::name)
                .containsExactly("example-agent", "requests", "small-llm");

        var image = components.get(0);
        assertThat(image.type()).isEqualTo("container");
        assertThat(image.sha256()).isEqualTo("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855");
        assertThat(image.licenses()).containsExactly("Apache-2.0");
        assertThat(image.modelCard()).isNull();
        assertThat(image.isMachineLearningModel()).isFalse();

        assertThat(components.get(1).licenses()).containsExactly("Apache-2.0 OR MIT");
        assertThat(components.get(1).purl()).isEqualTo("pkg:pypi/requests@2.32.3");
    }

    @Test
    void readsModelCardOfMachineLearningModels() {
        var model = CycloneDxBom.parse(mlBom()).components().get(2);

        assertThat(model.isMachineLearningModel()).isTrue();
        assertThat(model.group()).isEqualTo("example");
        assertThat(model.licenses()).containsExactly("Custom model license");
        assertThat(model.modelCard()).isEqualTo(new CycloneDxBom.ModelCard("text-generation", "llama",
                "LlamaForCausalLM", "self-supervised", List.of("dataset-1", "example-corpus"), "Q4_K_M"));
    }

    @Test
    void minimalDocumentHasNoComponents() {
        var bom = CycloneDxBom.parse("{\"bomFormat\":\"CycloneDX\",\"specVersion\":\"1.5\"}");

        assertThat(bom.components()).isEmpty();
        assertThat(bom.serialNumber()).isNull();
        assertThat(bom.subjectName()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "",
            "not json",
            "[]",
            "{\"specVersion\":\"1.6\"}",
            "{\"bomFormat\":\"SPDX\",\"specVersion\":\"1.6\"}",
            "{\"bomFormat\":\"CycloneDX\"}",
            "{\"bomFormat\":\"CycloneDX\",\"specVersion\":\"1.6\",\"components\":{}}"
    })
    void rejectsInvalidDocuments(String json) {
        assertThatThrownBy(() -> CycloneDxBom.validate(json)).isInstanceOf(InvalidBillOfMaterialsException.class);
    }

    @Test
    void summaryKeepsTheFirstComponentsAndCountsAll() {
        var summary = CycloneDxBom.parse(mlBom()).summary(1);

        assertThat(summary.specVersion()).isEqualTo("1.6");
        assertThat(summary.subjectName()).isEqualTo("example-agent");
        assertThat(summary.components()).extracting(CycloneDxBom.Component::name).containsExactly("example-agent");
        assertThat(summary.componentCount()).isEqualTo(3);
        assertThat(summary.isTruncated()).isTrue();

        assertThat(CycloneDxBom.parse(mlBom()).summary(3).isTruncated()).isFalse();
    }

    @Test
    void rejectsDocumentsLargerThanTheLimitWith413() {
        var bom = mlBom();
        var size = bom.getBytes(StandardCharsets.UTF_8).length;

        CycloneDxBom.validate(bom, size);
        assertThatThrownBy(() -> CycloneDxBom.validate(bom, size - 1))
                .isInstanceOf(BillOfMaterialsTooLargeException.class)
                .isInstanceOf(InvalidBillOfMaterialsException.class);
        assertThat(BillOfMaterialsTooLargeException.class.getAnnotation(ResponseStatus.class).value())
                .isEqualTo(HttpStatus.PAYLOAD_TOO_LARGE);
        // Counted in UTF-8 bytes, not chars
        assertThatThrownBy(() -> CycloneDxBom.checkSize("\u00e4\u00e4", 3)).isInstanceOf(BillOfMaterialsTooLargeException.class);
    }
}
