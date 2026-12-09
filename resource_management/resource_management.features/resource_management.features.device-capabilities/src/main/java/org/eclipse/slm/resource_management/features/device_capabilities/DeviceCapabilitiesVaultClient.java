package org.eclipse.slm.resource_management.features.device_capabilities;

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
import java.util.UUID;

@Component
public class DeviceCapabilitiesVaultClient {
    private final static Logger LOG = LoggerFactory.getLogger(DeviceCapabilitiesVaultClient.class);

    public final static String VAULT_SECRETS_ENGINE_NAME = "capabilities";
    public final static String VAULT_POLICY_PREFIX = "capability_";

    private final VaultClient vaultAdminClient;

    @Autowired
    public DeviceCapabilitiesVaultClient(VaultClientFactory vaultClientFactory) {
        this(vaultClientFactory.createAdminClient());
    }

    public DeviceCapabilitiesVaultClient(VaultClient vaultClient) {
        this.vaultAdminClient = vaultClient;
    }

    public static String getCapabilityServicePolicyName(UUID capabilityServiceId) {
        return VAULT_POLICY_PREFIX + capabilityServiceId;
    }

    public static String getCapabilityServicePolicyRule(UUID capabilityServiceId) {
        return "path \""+ VAULT_SECRETS_ENGINE_NAME +"/data/" + capabilityServiceId + "\" { capabilities = [\"list\", \"read\"] }";
    }

    public static String getSecretPathForDeviceCapabilityServiceSecrets(UUID capabilityServiceId) {
        return capabilityServiceId.toString();
    }

    public Map<String, String> getDeviceCapabilityServiceSecrets(UUID capabilityServiceId) {
        try {
            return vaultAdminClient.kv(DeviceCapabilitiesVaultClient.VAULT_SECRETS_ENGINE_NAME)
                    .getSecretsOfPathOrThrow(getSecretPathForDeviceCapabilityServiceSecrets(capabilityServiceId))
                    .getData();
        } catch (VaultKvSecretsNotFoundException e) {
            return Map.of();
        }
    }

    public void addDeviceCapabilityServiceSecrets(CapabilityService capabilityService, Map<String, String> configParameters, String fullPathOwnerGroupId) {
        var secretsConfigParameter = CapabilityUtil.getSecretConfigParameter(capabilityService.getCapability(), configParameters);
        var secretsPath = getSecretPathForDeviceCapabilityServiceSecrets(capabilityService.getServiceId());
        this.vaultAdminClient.kv(VAULT_SECRETS_ENGINE_NAME).addSecretsToKvEngine(secretsPath, secretsConfigParameter);

        var capabilityPolicyName = DeviceCapabilitiesVaultClient.getCapabilityServicePolicyName(capabilityService.getServiceId());
        var capabilityPolicyRule = DeviceCapabilitiesVaultClient.getCapabilityServicePolicyRule(capabilityService.getServiceId());
        this.vaultAdminClient.acl().createOrUpdatePolicy(capabilityPolicyName, capabilityPolicyRule);
        this.vaultAdminClient.acl().addPolicyToGroup(fullPathOwnerGroupId, capabilityPolicyName);
    }

    public void deleteDeviceCapabilityServiceSecrets(
        UUID capabilityServiceId
    ) {
        var secretsPath = getSecretPathForDeviceCapabilityServiceSecrets(capabilityServiceId);
        vaultAdminClient.kv(DeviceCapabilitiesVaultClient.VAULT_SECRETS_ENGINE_NAME).deleteSecretFromKvEngine(secretsPath);
        this.vaultAdminClient.acl().deletePolicy(DeviceCapabilitiesVaultClient.getCapabilityServicePolicyName(capabilityServiceId));
    }
}
