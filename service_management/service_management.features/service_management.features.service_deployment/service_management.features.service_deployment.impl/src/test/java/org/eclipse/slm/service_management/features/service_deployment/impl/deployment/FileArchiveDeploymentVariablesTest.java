package org.eclipse.slm.service_management.features.service_deployment.impl.deployment;

import org.eclipse.slm.common.minio.client.MinioClient;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceOffering;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.InvalidServiceOfferingDefinitionException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.filearchive.FileArchiveDeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOption;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionCategory;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionType;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionValue;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionValueType;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersion;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class FileArchiveDeploymentVariablesTest {

    @Test
    void replacesOptionReferences() throws Exception {
        assertThat(FileArchiveDeploymentVariables.substituteOptionValues("run ${exec} as ${user} $HOME",
                Map.of("exec", "python3 app.py", "user", "pi"))).isEqualTo("run python3 app.py as pi $HOME");
    }

    @Test
    void keepsTextWithoutReferences() throws Exception {
        assertThat(FileArchiveDeploymentVariables.substituteOptionValues("plain", Map.of())).isEqualTo("plain");
    }

    @Test
    void unknownOptionIsInvalid() {
        assertThatThrownBy(() -> FileArchiveDeploymentVariables.substituteOptionValues("${missing}", Map.of()))
                .isInstanceOf(InvalidServiceOfferingDefinitionException.class);
    }

    private static ServiceOfferingVersion archiveVersion(Map<String, Object> variables, Map<String, String> secretVariables) {
        var archive = new FileArchiveDeploymentDefinition();
        archive.setArchivePath("offerings/x/1.0.0/app.tar.gz");
        archive.setArchiveFilename("app.tar.gz");
        archive.setArchiveType("tar.gz");
        archive.setVariables(variables);
        archive.setSecretVariables(secretVariables);
        var version = new ServiceOfferingVersion(UUID.randomUUID(), new ServiceOffering(UUID.randomUUID()), "1.0.0", archive);
        version.setServiceOptionCategories(List.of(new ServiceOptionCategory(0L, "Access", List.of(
                new ServiceOption("app", "CLIENT_SECRET", "CLIENT_SECRET", "", ServiceOptionType.ENVIRONMENT_VARIABLE,
                        "SLM_CLIENT_SECRET", ServiceOptionValueType.DEPLOYMENT_VARIABLE, false, false),
                new ServiceOption("app", "CLIENT_ID", "CLIENT_ID", "", ServiceOptionType.ENVIRONMENT_VARIABLE,
                        "SLM_CLIENT_ID", ServiceOptionValueType.DEPLOYMENT_VARIABLE, false, false)))));
        return version;
    }

    private static final List<ServiceOptionValue> VALUES = List.of(
            new ServiceOptionValue("app|CLIENT_SECRET", "s3cr3t"),
            new ServiceOptionValue("app|CLIENT_ID", "slm-service-1"));

    @Test
    void clientSecretGoesOnlyIntoSecretVariables() throws Exception {
        var version = archiveVersion(Map.of("client_id", "${CLIENT_ID}"), Map.of("client_secret", "${CLIENT_SECRET}"));
        var vars = new HashMap<String, Object>();
        var secretVars = new HashMap<String, String>();

        FileArchiveDeploymentVariables.add(mock(MinioClient.class), version, VALUES, UUID.randomUUID(), "svc", vars,
                secretVars, Set.of("app|CLIENT_SECRET"));

        assertThat(vars).containsEntry("client_id", "slm-service-1");
        assertThat(vars.values()).doesNotContain("s3cr3t");
        assertThat(secretVars).containsEntry("client_secret", "s3cr3t");
    }

    @Test
    void clientSecretInAPlainVariableIsInvalid() {
        var version = archiveVersion(Map.of("client_secret", "${CLIENT_SECRET}"), Map.of());

        assertThatThrownBy(() -> FileArchiveDeploymentVariables.add(mock(MinioClient.class), version, VALUES,
                UUID.randomUUID(), "svc", new HashMap<>(), new HashMap<>(), Set.of("app|CLIENT_SECRET")))
                .isInstanceOf(InvalidServiceOfferingDefinitionException.class)
                .hasMessageContaining("secretVariables");
    }
}
