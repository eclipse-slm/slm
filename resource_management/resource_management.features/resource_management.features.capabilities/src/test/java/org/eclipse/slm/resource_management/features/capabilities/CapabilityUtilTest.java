package org.eclipse.slm.resource_management.features.capabilities;

import org.eclipse.slm.resource_management.features.capabilities.model.Capability;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

public class CapabilityUtilTest {

    static Capability capability;
    static Map<String, String> configParams;

    @BeforeAll
    public static void beforeAll() {
        capability = CapabilityUtilTestConfig.getDeviceCapability();
        configParams = CapabilityUtilTestConfig.configParameter;
    }

    @Test
    public void testGetNonSecretConfigParameter() {
        Map<String, String> nonSecretConfigParameter = CapabilityUtil.getNonSecretConfigParameter(
                capability,
                configParams
        );

        assertThat(nonSecretConfigParameter).isNotNull();
        assertThat(nonSecretConfigParameter).hasSize(1);
        assertThat(nonSecretConfigParameter.get("username"))
                .isEqualTo(configParams.get("username"));
    }

    @Test
    public void testGetSecretConfigParameter() {
        Map<String, String> nonSecretConfigParameter = CapabilityUtil.getSecretConfigParameter(
                capability,
                configParams
        );

        assertThat(nonSecretConfigParameter).isNotNull();
        assertThat(nonSecretConfigParameter).hasSize(1);
        assertThat(nonSecretConfigParameter.get("password"))
                .isEqualTo(configParams.get("password"));
    }

    @Test
    public void testWithDefaultConfigParametersFillsMissingNonSecretValues() {
        // username and password both have the default "" ; the secret one is never filled in
        Map<String, String> result = CapabilityUtil.withDefaultConfigParameters(capability, Map.of());

        assertThat(result).containsEntry("username", "").doesNotContainKey("password");
    }

    @Test
    public void testWithDefaultConfigParametersNeverAppliesSecretDefaults() {
        // The test capability has a secret parameter "password" with the default "": whatever the default is, the
        // result must contain no secret parameter the caller did not send, so no secret reaches the service meta
        Map<String, String> result = CapabilityUtil.withDefaultConfigParameters(capability, Map.of());

        assertThat(CapabilityUtil.getSecretConfigParameter(capability, result)).isEmpty();
        assertThat(CapabilityUtil.getNonSecretConfigParameter(capability, result)).containsOnlyKeys("username");
    }

    @Test
    public void testWithDefaultConfigParametersKeepsGivenValues() {
        Map<String, String> result = CapabilityUtil.withDefaultConfigParameters(
                capability, Map.of("username", "given", "other", "x"));

        assertThat(result).containsEntry("username", "given").containsEntry("other", "x");
    }

    @Test
    public void testWithDefaultConfigParametersAcceptsNull() {
        assertThat(CapabilityUtil.withDefaultConfigParameters(capability, null)).containsKey("username");
    }
}
