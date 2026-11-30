package org.eclipse.slm.ansible_service.api.model;

/** Reference to a KV secret in Vault: secrets engine name and path inside the engine. */
public record VaultSecretRef(String engine, String path) {
}
