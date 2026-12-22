package org.eclipse.slm.resource_management.features.device_capabilities.jobs;

import org.eclipse.slm.resource_management.common.jobguard.DelayedJobToken;
import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.resource_management.common.adapters.ResourcesVaultClient;
import org.eclipse.slm.resource_management.common.resources.ResourcesManager;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.UUID;

/**
 * Issues the certificate of a resource for capabilities whose INSTALL action sets
 * {@code issueResourceCertificate} (e.g. the self description service): the certificate is signed by the
 * intermediate CA of the resource (created together with the resource) with the IP (else hostname) of the resource
 * as common name and IP SAN.
 */
@Component
public class ResourceCertificateIssuer {

    public static final String CERTIFICATE_VAR = "resource_certificate";
    public static final String PRIVATE_KEY_VAR = "resource_private_key";

    private final ResourcesVaultClient resourcesVaultClient;
    private final ResourcesManager resourcesManager;

    public ResourceCertificateIssuer(ResourcesVaultClient resourcesVaultClient, ResourcesManager resourcesManager) {
        this.resourcesVaultClient = resourcesVaultClient;
        this.resourcesManager = resourcesManager;
    }

    /** Secret variables for the job: certificate (with CA chain) and private key, both PEM. */
    public Map<String, String> issueSecretVars(UUID resourceId, JwtAuthenticationToken jwtAuthenticationToken) {
        var resource = this.resourcesManager.getResourceByIdOrThrow(resourceId, DelayedJobToken.accessOf(jwtAuthenticationToken));
        var ip = resource.getIp();
        var commonName = ip != null && !ip.isBlank() ? ip : resource.getHostname();
        if (commonName == null || commonName.isBlank()) {
            throw new IllegalStateException("Resource '" + resourceId + "' has neither IP nor hostname");
        }
        var issued = this.resourcesVaultClient.issueResourceCertificate(resourceId, commonName,
                ip != null && !ip.isBlank() ? ip : null);
        return Map.of(CERTIFICATE_VAR, issued.certificateWithChain(), PRIVATE_KEY_VAR, issued.privateKey());
    }
}
