package org.eclipse.slm.service_management.features.service_deployment.impl.deployment;

import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.InvalidServiceOfferingDefinitionException;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
}
