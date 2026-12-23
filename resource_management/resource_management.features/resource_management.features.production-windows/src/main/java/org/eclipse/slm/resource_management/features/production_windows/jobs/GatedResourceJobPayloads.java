package org.eclipse.slm.resource_management.features.production_windows.jobs;

import org.eclipse.slm.common.credentials.vault.OwnerGroupVault;
import org.eclipse.slm.vault.client.VaultClient;
import org.eclipse.slm.vault.client.VaultClientFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Keeps the payloads of the {@link GatedResourceJob}s in Vault, because they can contain passwords. The path is not
 * below an owner group, so no policy of a group covers it: only the backend services can read it.
 */
@Component
public class GatedResourceJobPayloads {

    static final String VAULT_ENGINE = OwnerGroupVault.RESOURCES_ENGINE;
    static final String VAULT_FOLDER = "waiting-jobs";

    private static final String KEY = "payload";

    private final VaultClient vaultAdminClient;

    @Autowired
    public GatedResourceJobPayloads(VaultClientFactory vaultClientFactory) {
        this(vaultClientFactory.createAdminClient());
    }

    GatedResourceJobPayloads(VaultClient vaultAdminClient) {
        this.vaultAdminClient = vaultAdminClient;
    }

    void write(UUID ref, String payload) {
        this.vaultAdminClient.kv(VAULT_ENGINE).addSecretsToKvEngine(pathOf(ref), Map.of(KEY, payload));
    }

    /** @return empty if it does not exist; throws if Vault cannot be asked */
    Optional<String> read(UUID ref) {
        return this.vaultAdminClient.kv(VAULT_ENGINE).getSecretsOfPath(pathOf(ref))
                .map(secrets -> secrets.getData().get(KEY));
    }

    /** Does nothing if it does not exist. */
    void delete(UUID ref) {
        this.vaultAdminClient.kv(VAULT_ENGINE).deleteSecretFromKvEngine(pathOf(ref));
    }

    private static String pathOf(UUID ref) {
        return VAULT_FOLDER + "/" + ref;
    }
}
