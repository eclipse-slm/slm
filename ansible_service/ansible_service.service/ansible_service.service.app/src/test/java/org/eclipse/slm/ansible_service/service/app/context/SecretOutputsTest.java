package org.eclipse.slm.ansible_service.service.app.context;

import org.eclipse.slm.ansible_service.api.model.AnsibleJobErrorCode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class SecretOutputsTest {

    private final SecretOutputs outputs = new SecretOutputs(List.of("resources", "other/clusters"));

    @Test
    void nullAndBlankMeanNoOutput() {
        assertThat(outputs.parse(null)).isNull();
        assertThat(outputs.parse("  ")).isNull();
    }

    @Test
    void splitsEngineAndPath() {
        var target = outputs.parse("resources/1234-abcd");
        assertThat(target.engine()).isEqualTo("resources");
        assertThat(target.path()).isEqualTo("1234-abcd");
        assertThat(outputs.parse("other/clusters/x/y").path()).isEqualTo("clusters/x/y");
    }

    @ParameterizedTest
    @ValueSource(strings = {"resources", "/resources/x", "resources/", "resources//x", "resources/../credentials/x",
            "resources/./x", "resources/x/..", "re sources/x", "resources/a b", "resources\\x", "resources/x?y"})
    void malformedPathsAreInvalid(String path) {
        assertThatThrownBy(() -> outputs.parse(path)).isInstanceOfSatisfying(JobPreparationException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(AnsibleJobErrorCode.INVALID_REQUEST));
    }

    @Test
    void tooLongPathIsInvalid() {
        assertThatThrownBy(() -> outputs.parse("resources/" + "a".repeat(300)))
                .isInstanceOfSatisfying(JobPreparationException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(AnsibleJobErrorCode.INVALID_REQUEST));
    }

    @ParameterizedTest
    @ValueSource(strings = {"credentials/x", "Credentials/x", "other/x", "other/clustersx/y", "unknown/x"})
    void blockedOrNotAllowedLocationsAreDenied(String path) {
        assertThatThrownBy(() -> outputs.parse(path)).isInstanceOfSatisfying(JobPreparationException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(AnsibleJobErrorCode.SECRET_ACCESS_DENIED));
    }

    @Test
    void credentialsEngineStaysBlockedEvenIfListed() {
        assertThatThrownBy(() -> new SecretOutputs(List.of("credentials")).parse("credentials/x"))
                .isInstanceOfSatisfying(JobPreparationException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(AnsibleJobErrorCode.SECRET_ACCESS_DENIED));
    }

    @Test
    void emptyAllowlistFailsClosed() {
        assertThatThrownBy(() -> new SecretOutputs(List.of()).parse("resources/x"))
                .isInstanceOfSatisfying(JobPreparationException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(AnsibleJobErrorCode.SECRET_ACCESS_DENIED));
    }

    @Test
    void writerWritesToTheTarget() {
        var vault = mock(VaultSecretReader.class);
        outputs.writer(outputs.parse("resources/c1"), vault).write(Map.of("kube_conf", "k"));
        verify(vault).putKv("resources", "c1", Map.of("kube_conf", "k"));
    }

    @Test
    void writerFailureIsClassifiedWithoutLeakingTheExceptionMessage() {
        var vault = mock(VaultSecretReader.class);
        doThrow(new IllegalStateException("token hvs.SECRET value-xyz")).when(vault).putKv(any(), any(), any());
        var writer = outputs.writer(outputs.parse("resources/c1"), vault);

        assertThatThrownBy(() -> writer.write(Map.of("a", "value-xyz")))
                .isInstanceOfSatisfying(JobPreparationException.class, e -> {
                    assertThat(e.getErrorCode()).isIn(AnsibleJobErrorCode.DEPENDENCY_UNAVAILABLE,
                            AnsibleJobErrorCode.SECRET_ACCESS_DENIED);
                    assertThat(e.getMessage()).doesNotContain("hvs.SECRET").doesNotContain("value-xyz");
                    assertThat(e.getCause()).isNull();
                });
    }

    @Test
    void authenticateFailureIsSanitized() {
        var vault = mock(VaultSecretReader.class);
        doThrow(new IllegalStateException("jwt eyJhbGciOi")).when(vault).ensureAuthenticated();

        assertThatThrownBy(() -> outputs.writer(outputs.parse("resources/c1"), vault).authenticate())
                .isInstanceOfSatisfying(JobPreparationException.class,
                        e -> assertThat(e.getMessage()).doesNotContain("eyJhbGciOi"));
    }
}
