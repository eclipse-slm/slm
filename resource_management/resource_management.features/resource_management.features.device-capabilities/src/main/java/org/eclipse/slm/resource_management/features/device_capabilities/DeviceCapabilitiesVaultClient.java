package org.eclipse.slm.resource_management.features.device_capabilities;

import org.eclipse.slm.common.credentials.vault.OwnerGroupVault;
import org.eclipse.slm.vault.client.VaultClient;
import org.eclipse.slm.vault.client.VaultClientFactory;
import org.eclipse.slm.vault.client.exceptions.VaultKvSecretsNotFoundException;
import org.eclipse.slm.resource_management.features.capabilities.CapabilityUtil;
import org.eclipse.slm.resource_management.features.capabilities.model.CapabilityService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Map;

@Component
public class DeviceCapabilitiesVaultClient {
    private final static Logger LOG = LoggerFactory.getLogger(DeviceCapabilitiesVaultClient.class);

    public final static String VAULT_SECRETS_ENGINE_NAME = OwnerGroupVault.CAPABILITIES_ENGINE;

    private final VaultClient vaultAdminClient;

    @Autowired
    public DeviceCapabilitiesVaultClient(VaultClientFactory vaultClientFactory) {
        this(vaultClientFactory.createAdminClient());
    }

    public DeviceCapabilitiesVaultClient(VaultClient vaultClient) {
        this.vaultAdminClient = vaultClient;
    }

    /** Id of the Vault group of the owner group: the secrets of its capability services are stored below it. */
    public String getVaultGroupId(String fullPathOwnerGroupId) {
        return OwnerGroupVault.groupId(this.vaultAdminClient, fullPathOwnerGroupId);
    }

    public Map<String, String> getDeviceCapabilityServiceSecrets(CapabilityService capabilityService) {
        try {
            return vaultAdminClient.kv(DeviceCapabilitiesVaultClient.VAULT_SECRETS_ENGINE_NAME)
                    .getSecretsOfPathOrThrow(capabilityService.getVaultPath())
                    .getData();
        } catch (VaultKvSecretsNotFoundException e) {
            return Map.of();
        }
    }

    public void addDeviceCapabilityServiceSecrets(CapabilityService capabilityService, Map<String, String> configParameters) {
        var secretsConfigParameter = CapabilityUtil.getSecretConfigParameter(capabilityService.getCapability(), configParameters);
        this.vaultAdminClient.kv(VAULT_SECRETS_ENGINE_NAME)
                .addSecretsToKvEngine(capabilityService.getVaultPath(), secretsConfigParameter);
    }

    public void deleteDeviceCapabilityServiceSecrets(CapabilityService capabilityService) {
        if (capabilityService.getVaultPath() == null) {
            return;
        }
        vaultAdminClient.kv(DeviceCapabilitiesVaultClient.VAULT_SECRETS_ENGINE_NAME)
                .deleteSecretFromKvEngine(capabilityService.getVaultPath());
    }
}
