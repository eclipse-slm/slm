package org.eclipse.slm.resource_management.common.adapters;

import org.eclipse.slm.common.credentials.vault.OwnerGroupVault;
import org.eclipse.slm.vault.client.*;
import org.eclipse.slm.vault.client.exceptions.VaultGroupNotFoundException;
import org.eclipse.slm.vault.client.exceptions.VaultRuntimeException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.*;

@Component
public class ResourcesVaultClient {

    private final Logger LOG = LoggerFactory.getLogger(ResourcesVaultClient.class);

    public final static String VAULT_SECRET_ENGINE_NAME = OwnerGroupVault.RESOURCES_ENGINE;
    public final static String VAULT_SLM_ROOT_PKI_NAME = "pki_root_slm";

    private final VaultClient vaultAdminClient;

    public static String getIntermediatePkiNameOfResource(UUID resourceId) {
        return "resource-" + resourceId;
    }

    @Autowired
    public ResourcesVaultClient(VaultClientFactory vaultClientFactory) {
        this.vaultAdminClient = vaultClientFactory.createAdminClient();
    }

    public ResourcesVaultClient(VaultClient vaultAdminClient) {
        this.vaultAdminClient = vaultAdminClient;
    }

    /**
     * Whether the owner group has a Vault group. Vault groups exist for the personal groups of the users
     * ({@code /users/<id>}), the shared user groups created by the platform management ({@code /userGroups/<name>})
     * and the groups of the backend services; a resource can only be owned by one of them.
     */
    public boolean ownerGroupHasVaultGroup(String fullPathOwnerGroupId) {
        try {
            this.vaultAdminClient.acl().getGroupByName(fullPathOwnerGroupId);
            return true;
        } catch (VaultGroupNotFoundException e) {
            return false;
        }
    }

    /**
     * Folder for the secrets of a new resource. The policy of the owner group covers everything below its path, so
     * nothing has to be granted for a single resource.
     */
    public String createVaultPath(UUID resourceId, String fullPathOwnerGroupId) {
        return OwnerGroupVault.devicePath(OwnerGroupVault.groupId(this.vaultAdminClient, fullPathOwnerGroupId), resourceId);
    }

    /** @param vaultPath {@link #createVaultPath path} stored with the resource */
    public Map<String, String> getSecretsForResource(String vaultPath, String name) {
        return this.vaultAdminClient.kv(ResourcesVaultClient.VAULT_SECRET_ENGINE_NAME)
                .getSecretsOfPathOrThrow(vaultPath + "/" + name).getData();
    }

    public void addSecretsForResource(String vaultPath, String name, Map<String, String> secretsOfResource) {
        this.vaultAdminClient.kv(ResourcesVaultClient.VAULT_SECRET_ENGINE_NAME)
                .addSecretsToKvEngine(vaultPath + "/" + name, secretsOfResource);
    }

    public void removeSecretsForResource(String vaultPath) {
        var kv = vaultAdminClient.kv(ResourcesVaultClient.VAULT_SECRET_ENGINE_NAME);
        for (var secretKey : kv.listSecretKeysOfPath(vaultPath)) {
            kv.deleteSecretFromKvEngine(vaultPath + "/" + secretKey);
        }
    }

    public void createIntermediateCertificateAuthority(UUID resourceId, String resourceIp, String resourceHostname) {
        try {
            var domains = new ArrayList<String>();

            if (resourceHostname != null) {
                domains.add(resourceHostname);
            }
            if ((resourceIp != null)) {
                domains.add(resourceIp);
            }

            var pkiName = ResourcesVaultClient.getIntermediatePkiNameOfResource(resourceId);
            var commonName = "Resource '" + resourceId + "' Intermediate CA";
            var issuerName = "resource-" + resourceId + "-intermediate-ca";
            var roleName = "resource";
            this.vaultAdminClient.pki().createIntermediateCA(pkiName, commonName, issuerName, ResourcesVaultClient.VAULT_SLM_ROOT_PKI_NAME);
            this.vaultAdminClient.pki().createIntermediateRole(pkiName, domains, roleName);
        } catch (Exception e) {
            throw new VaultRuntimeException("Could not create Intermediate Certificate Authority for resource '" + resourceId + "'", e);
        }
    }

    /**
     * Issues a certificate for the resource from its intermediate CA (role {@code resource}, see
     * {@link #createIntermediateCertificateAuthority}) with {@code commonName} and, if given, the IP as SAN.
     * The result contains the private key and must only be passed on as secret.
     */
    public IssuedResourceCertificate issueResourceCertificate(UUID resourceId, String commonName, String ipSan) {
        try {
            var pkiName = ResourcesVaultClient.getIntermediatePkiNameOfResource(resourceId);
            var issued = this.vaultAdminClient.pki().issueCertificate(pkiName, "resource", commonName, ipSan, null);
            var chain = new StringBuilder(issued.getCertificate());
            if (issued.getCaChain() != null) {
                for (var ca : issued.getCaChain()) {
                    chain.append('\n').append(ca);
                }
            }
            return new IssuedResourceCertificate(chain.toString(), issued.getPrivateKey());
        } catch (Exception e) {
            // no cause: the Vault error may echo request data
            throw new VaultRuntimeException("Could not issue certificate for resource '" + resourceId + "'");
        }
    }

    /** Certificate (PEM, followed by the CA chain) and private key (PEM) of a resource; the key is never printed. */
    public record IssuedResourceCertificate(String certificateWithChain, String privateKey) {
        @Override
        public String toString() {
            return "IssuedResourceCertificate[certificateWithChain=" + certificateWithChain + ", privateKey=***]";
        }
    }

    public void removeIntermediateCertificateAuthority(UUID resourceId) {
        try {
            var pkiName = ResourcesVaultClient.getIntermediatePkiNameOfResource(resourceId);
            this.vaultAdminClient.pki().deleteIntermediateCA(pkiName);
        } catch (Exception e) {
            throw new VaultRuntimeException("Could not delete Intermediate Certificate for resource '" + resourceId + "'", e);
        }
    }

}
