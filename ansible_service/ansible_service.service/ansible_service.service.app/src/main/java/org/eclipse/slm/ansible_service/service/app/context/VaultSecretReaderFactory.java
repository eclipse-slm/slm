package org.eclipse.slm.ansible_service.service.app.context;

import org.eclipse.slm.ansible_service.service.app.security.JobIdentity;
import org.eclipse.slm.common.credentials.model.Credential;
import org.eclipse.slm.common.credentials.persistence.VaultCredentialRepository;
import org.eclipse.slm.common.vault.client.VaultClientFactory;
import org.eclipse.slm.common.vault.client.auth.VaultJwtAuthentication;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Creates {@link VaultSecretReader}s: system jobs use the admin client, user jobs log in with their JWT. */
@Component
public class VaultSecretReaderFactory {

    private final VaultClientFactory vaultClientFactory;

    public VaultSecretReaderFactory(VaultClientFactory vaultClientFactory) {
        this.vaultClientFactory = vaultClientFactory;
    }

    public VaultSecretReader create(JobIdentity identity) {
        var client = identity.system()
                ? this.vaultClientFactory.createAdminClient()
                : this.vaultClientFactory.createClient(
                        new VaultJwtAuthentication(this.vaultClientFactory.getVaultUrl(), identity.bearerToken()));
        var credentials = new VaultCredentialRepository(client);

        return new VaultSecretReader() {
            @Override
            public Credential credential(UUID credentialId) {
                return credentials.findCredentialOrThrow(credentialId);
            }

            @Override
            public Optional<Map<String, String>> kv(String engine, String path) {
                // LinkedHashMap instead of Map.copyOf: tolerates null values from Vault JSON.
                return client.kv(engine).getSecretsOfPath(path)
                        .map(s -> Collections.unmodifiableMap(new LinkedHashMap<>(s.getData())));
            }
        };
    }
}
