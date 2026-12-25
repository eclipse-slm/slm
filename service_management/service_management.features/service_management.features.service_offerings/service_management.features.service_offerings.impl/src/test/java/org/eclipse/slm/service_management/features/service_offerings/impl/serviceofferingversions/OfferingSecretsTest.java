package org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceOfferingEnvironmentVariable;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.docker.compose.DockerComposeDeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.docker.container.DockerContainerDeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.MaskedSecretWithoutValueException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.filearchive.FileArchiveDeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.kubernetes.KubernetesDeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.DeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOption;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionCategory;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionType;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionValueType;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.OfferingSecrets;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersion;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersionContentHash;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersionDTOApi;
import org.eclipse.slm.common.utils.objectmapper.ObjectMapperUtils;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OfferingSecretsTest {

    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();

    private static ServiceOption option(String relation, String key, Object defaultValue, ServiceOptionValueType type) {
        return new ServiceOption(relation, key, key, "", ServiceOptionType.ENVIRONMENT_VARIABLE, defaultValue, type,
                List.of("a"), true, true);
    }

    private static ServiceOfferingVersion version(DeploymentDefinition definition, ServiceOption... options) {
        var version = new ServiceOfferingVersion(UUID.randomUUID(), null, "1.0.0", definition);
        version.setServiceOptionCategories(List.of(new ServiceOptionCategory(1L, "Common", List.of(options))));
        return version;
    }

    private static ServiceOfferingVersion container(String password) {
        var definition = new DockerContainerDeploymentDefinition();
        definition.setImageRepository("nginx");
        definition.setEnvironmentVariables(List.of(new ServiceOfferingEnvironmentVariable("PW", password),
                new ServiceOfferingEnvironmentVariable("LEVEL", "info")));
        return version(definition, option("", "PW", password, ServiceOptionValueType.PASSWORD),
                option("", "LEVEL", "info", ServiceOptionValueType.STRING));
    }

    private static ServiceOfferingVersion archive(Map<String, String> secretVariables) {
        var definition = new FileArchiveDeploymentDefinition();
        definition.setSecretVariables(secretVariables);
        return version(definition);
    }

    private static String maskedJson(ServiceOfferingVersion version) throws Exception {
        var dto = ObjectMapperUtils.map(version, ServiceOfferingVersionDTOApi.class);
        OfferingSecrets.mask(dto);
        return MAPPER.writeValueAsString(Map.of("definition", dto.getDeploymentDefinition(),
                "categories", dto.getServiceOptionCategories()));
    }

    @Test
    void passwordOfAContainerIsMaskedInOptionAndEnvironmentAndTheVersionStaysUnchanged() throws Exception {
        var version = container("hunter2");
        var hash = version.getContentHash();

        assertThat(maskedJson(version)).doesNotContain("hunter2").contains("******", "info", "nginx");

        assertThat(version.getContentHash()).isEqualTo(hash);
    }

    @Test
    void onlyMaskedValuesDifferFromTheOriginal() throws Exception {
        var version = container("hunter2");
        var original = MAPPER.writeValueAsString(Map.of("definition", version.getDeploymentDefinition(),
                "categories", version.getServiceOptionCategories()));

        assertThat(MAPPER.readTree(maskedJson(version)))
                .isEqualTo(MAPPER.readTree(original.replace("hunter2", "******")));
    }

    @Test
    void fixedSecretVariablesAreMaskedButReferencesAreNot() throws Exception {
        assertThat(maskedJson(archive(Map.of("fixed", "hunter2", "mixed", "x-${PW}", "reference", "${PW}"))))
                .contains("\"fixed\":\"******\"", "\"mixed\":\"******\"", "\"reference\":\"${PW}\"");
    }

    @Test
    void knownSecretsAreMaskedInFilesToo() throws Exception {
        var compose = new DockerComposeDeploymentDefinition();
        compose.setComposeFile("services:\n  db:\n    environment:\n      PW: hunter2\n      OTHER: hunter21");
        compose.setDotEnvFile("PW=hunter2");
        compose.setEnvFiles(Map.of("db.env", "PW=\"hunter2\""));
        assertThat(maskedJson(version(compose, option("db", "PW", "hunter2", ServiceOptionValueType.PASSWORD))))
                .contains("PW: ******", "PW=******", "hunter21").doesNotContain("hunter2\\n", "=hunter2");

        var kubernetes = new KubernetesDeploymentDefinition();
        kubernetes.setManifestFile("data:\n  pw: aHVudGVyMg==\n");
        assertThat(maskedJson(version(kubernetes, option("s", "PW", "hunter2", ServiceOptionValueType.PASSWORD))))
                .doesNotContain("aHVudGVyMg");
    }

    @Test
    void maskedVersionSentBackHasTheStoredValuesAndTheSameHash() {
        for (var stored : List.of(container("hunter2"), archive(Map.of("a", "hunter2", "b", "${PW}")))) {
            var dto = ObjectMapperUtils.map(stored, ServiceOfferingVersionDTOApi.class);
            OfferingSecrets.mask(dto);
            var update = new ServiceOfferingVersion(stored.getId(), null, "1.0.0", dto.getDeploymentDefinition());
            update.setServiceOptionCategories(dto.getServiceOptionCategories());
            assertThat(update.getContentHash()).isNotEqualTo(stored.getContentHash());

            OfferingSecrets.restore(update, stored);

            assertThat(update.getContentHash()).isEqualTo(stored.getContentHash());
        }
    }

    @Test
    void maskWithoutStoredValueIsRejected() {
        assertThatThrownBy(() -> OfferingSecrets.restore(container("******"), null))
                .isInstanceOf(MaskedSecretWithoutValueException.class);
        assertThatThrownBy(() -> OfferingSecrets.restore(archive(Map.of("new", "******")), archive(Map.of("old", "x"))))
                .isInstanceOf(MaskedSecretWithoutValueException.class);
    }

    @Test
    void storedPasswordIsNotRestoredIntoAnOptionOfAnotherType() {
        var update = container("******");
        update.getServiceOptionCategories().get(0).getServiceOptions().get(0).setValueType(ServiceOptionValueType.STRING);

        assertThatThrownBy(() -> OfferingSecrets.restore(update, container("hunter2")))
                .isInstanceOf(MaskedSecretWithoutValueException.class);
    }

    @Test
    void comparisonShowsThatASecretChangedButNotItsValues() {
        var from = container("hunter2");
        var to = container("hunter3");

        assertThat(ServiceOfferingVersionContentHash.maskedCanonicalJson(from, null)).doesNotContain("hunter", "changed");
        assertThat(ServiceOfferingVersionContentHash.maskedCanonicalJson(to, from))
                .doesNotContain("hunter").contains("****** (changed)");
        assertThat(ServiceOfferingVersionContentHash.maskedCanonicalJson(from, from)).doesNotContain("changed");
    }
}
