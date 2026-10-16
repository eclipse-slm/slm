package org.eclipse.slm.ansible_service.service.app.context;

import org.eclipse.slm.common.credentials.model.Credential;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Reads secrets from Vault with the identity of a job. */
public interface VaultSecretReader {

    Credential credential(UUID credentialId);

    Optional<Map<String, String>> kv(String engine, String path);
}
