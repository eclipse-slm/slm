package org.eclipse.slm.ansible_service.service.app.context;

import org.eclipse.slm.common.credentials.model.Credential;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Reads secrets from Vault with the identity of a job. */
public interface VaultSecretReader {

    Credential credential(UUID credentialId);

    Optional<Map<String, String>> kv(String engine, String path);

    /** Logs in to Vault now (if not done yet), so a later write does not depend on a possibly expired token. */
    default void ensureAuthenticated() {
    }

    /** Adds {@code data} to the KV secret at {@code engine}/{@code path}; existing other keys are kept. */
    default void putKv(String engine, String path, Map<String, String> data) {
        throw new UnsupportedOperationException("Writing to Vault is not supported by this reader");
    }
}
