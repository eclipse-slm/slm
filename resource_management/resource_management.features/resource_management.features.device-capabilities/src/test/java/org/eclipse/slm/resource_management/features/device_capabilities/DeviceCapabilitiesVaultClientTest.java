package org.eclipse.slm.resource_management.features.device_capabilities;

import org.eclipse.slm.vault.client.VaultClient;
import org.eclipse.slm.vault.client.exceptions.VaultPolicyNotFoundException;
import org.eclipse.slm.vault.testing.VaultTestContainer;
import org.eclipse.slm.vault.testing.VaultTestContainerInitializer;
import org.eclipse.slm.resource_management.features.device_capabilities.DeviceCapabilitiesVaultClient;
import org.junit.jupiter.api.*;
import org.springframework.context.annotation.Import;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.*;

@Import(DeviceCapabilitiesVaultClientTestData.class)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@Testcontainers
public class DeviceCapabilitiesVaultClientTest {

    @Container private static final VaultTestContainer vaultContainer = new VaultTestContainer();
    private static VaultClient vaultAdminClient;
    private static DeviceCapabilitiesVaultClient deviceCapabilitiesVaultClient;

    @BeforeAll
    public static void beforeAll() {
        var vaultTestContainerInitializer = new VaultTestContainerInitializer(vaultContainer, false);
        vaultTestContainerInitializer.initUserGroup(DeviceCapabilitiesVaultClientTestData.TEST_GROUP_ID);

        vaultAdminClient = vaultContainer.getVaultAdminClient();
        vaultAdminClient.kv(DeviceCapabilitiesVaultClient.VAULT_SECRETS_ENGINE_NAME).createKvSecretEngine();
        deviceCapabilitiesVaultClient = new DeviceCapabilitiesVaultClient(vaultAdminClient);
    }

    @Test
    @Order(10)
    public void testAddSecretConfigParametersOfDeviceCapabilityService() {
        // Act
        deviceCapabilitiesVaultClient.addDeviceCapabilityServiceSecrets(
                DeviceCapabilitiesVaultClientTestData.deviceCapabilityService,
                DeviceCapabilitiesVaultClientTestData.configParameters,
                DeviceCapabilitiesVaultClientTestData.TEST_GROUP_ID
        );
        // Assert | Secrets added
        var secrets = deviceCapabilitiesVaultClient.getDeviceCapabilityServiceSecrets(DeviceCapabilitiesVaultClientTestData.deviceCapabilityService.getServiceId());
        assertThat(secrets)
                .hasSize(1)
                .containsEntry("password", DeviceCapabilitiesVaultClientTestData.configParameters.get("password"));
        // Assert | Policy created and assigned to user group
        var capabilityPolicyName = DeviceCapabilitiesVaultClient
                .getCapabilityServicePolicyName(DeviceCapabilitiesVaultClientTestData.deviceCapabilityService.getServiceId());
        var capabilityPolicy =  vaultAdminClient.acl().getPolicy(capabilityPolicyName);
        assertThat(capabilityPolicy).isNotNull();
        var vaultGroup = vaultAdminClient.acl().getGroupByName(DeviceCapabilitiesVaultClientTestData.TEST_GROUP_ID);
        assertThat(vaultGroup.getPolicies()).contains(capabilityPolicyName);

    }

    @Test
    @Order(20)
    public void testDeleteSecretConfigParametersOfDeviceCapabilityService() {
        // Act
        deviceCapabilitiesVaultClient.deleteDeviceCapabilityServiceSecrets(DeviceCapabilitiesVaultClientTestData.deviceCapabilityService.getServiceId());
        // Assert | Secrets deleted
        var secrets = deviceCapabilitiesVaultClient.getDeviceCapabilityServiceSecrets(
                DeviceCapabilitiesVaultClientTestData.deviceCapabilityService.getServiceId()
        );
        assertEquals(0, secrets.size());
        // Assert | Policy deleted
        var capabilityPolicyName = DeviceCapabilitiesVaultClient
                .getCapabilityServicePolicyName(DeviceCapabilitiesVaultClientTestData.deviceCapabilityService.getServiceId());
        assertThatThrownBy(() -> vaultAdminClient.acl().getPolicy(capabilityPolicyName))
                .isInstanceOf(VaultPolicyNotFoundException.class);
        var vaultGroup = vaultAdminClient.acl().getGroupByName(DeviceCapabilitiesVaultClientTestData.TEST_GROUP_ID);
        assertThat(vaultGroup.getPolicies()).doesNotContain(capabilityPolicyName);
    }
}
