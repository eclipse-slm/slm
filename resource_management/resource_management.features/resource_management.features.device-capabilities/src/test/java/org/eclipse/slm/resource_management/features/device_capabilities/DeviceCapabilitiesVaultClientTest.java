package org.eclipse.slm.resource_management.features.device_capabilities;

import org.eclipse.slm.common.credentials.vault.OwnerGroupVault;
import org.eclipse.slm.vault.client.VaultClient;
import org.eclipse.slm.vault.testing.VaultTestContainer;
import org.eclipse.slm.vault.testing.VaultTestContainerInitializer;
import org.eclipse.slm.resource_management.features.device_capabilities.DeviceCapabilitiesVaultClient;
import org.junit.jupiter.api.*;
import org.springframework.context.annotation.Import;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;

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
        var service = DeviceCapabilitiesVaultClientTestData.deviceCapabilityService;
        var groupId = deviceCapabilitiesVaultClient.getVaultGroupId(DeviceCapabilitiesVaultClientTestData.TEST_GROUP_ID);
        service.setVaultPath(OwnerGroupVault.capabilityPath(groupId, service.getServiceId()));
        var policiesBefore = vaultAdminClient.acl().getGroupByName(DeviceCapabilitiesVaultClientTestData.TEST_GROUP_ID).getPolicies();

        deviceCapabilitiesVaultClient.addDeviceCapabilityServiceSecrets(service, DeviceCapabilitiesVaultClientTestData.configParameters);

        // only the secret parameters are stored
        assertThat(deviceCapabilitiesVaultClient.getDeviceCapabilityServiceSecrets(service))
                .hasSize(1)
                .containsEntry("password", DeviceCapabilitiesVaultClientTestData.configParameters.get("password"));
        // the policies of the group are not touched: its own policy covers the path
        assertThat(vaultAdminClient.acl().getGroupByName(DeviceCapabilitiesVaultClientTestData.TEST_GROUP_ID).getPolicies())
                .isEqualTo(policiesBefore);
    }

    @Test
    @Order(20)
    public void testDeleteSecretConfigParametersOfDeviceCapabilityService() {
        var service = DeviceCapabilitiesVaultClientTestData.deviceCapabilityService;

        deviceCapabilitiesVaultClient.deleteDeviceCapabilityServiceSecrets(service);

        assertThat(deviceCapabilitiesVaultClient.getDeviceCapabilityServiceSecrets(service)).isEmpty();
    }
}
