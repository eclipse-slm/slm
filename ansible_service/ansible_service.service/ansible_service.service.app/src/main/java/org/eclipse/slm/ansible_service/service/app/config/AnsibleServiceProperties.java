package org.eclipse.slm.ansible_service.service.app.config;

import org.eclipse.slm.ansible_service.service.app.security.Issuers;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

/**
 * Configuration of the ansible_service ({@code ansible-service.*}).
 *
 * <p>The outer components may be {@code null} (e.g. in tests that only need one section); the nested records validate
 * themselves on construction and fail fast with an {@link IllegalArgumentException} naming the offending property.
 */
@ConfigurationProperties(prefix = "ansible-service")
public record AnsibleServiceProperties(Jobs jobs, Docker docker, Security security) {

    private static final String PREFIX = "ansible-service.";

    public record Jobs(
            int parallelism,
            int defaultTimeoutMinutes,
            String defaultImage,
            List<String> allowedImagePrefixes,
            double defaultCpus,
            long defaultMemoryMb,
            int containerUid,
            int containerGid,
            String repoCacheDir
    ) {
        public Jobs {
            positive(parallelism, "jobs.parallelism");
            positive(defaultTimeoutMinutes, "jobs.default-timeout-minutes");
            notBlank(defaultImage, "jobs.default-image");
            if (!(defaultCpus > 0) || Double.isInfinite(defaultCpus)) {
                throw new IllegalArgumentException(PREFIX + "jobs.default-cpus must be > 0");
            }
            positive(defaultMemoryMb, "jobs.default-memory-mb");
            notNegative(containerUid, "jobs.container-uid");
            notNegative(containerGid, "jobs.container-gid");
            notBlank(repoCacheDir, "jobs.repo-cache-dir");
            allowedImagePrefixes = allowedImagePrefixes == null ? List.of() : List.copyOf(allowedImagePrefixes);
        }
    }

    public record Docker(String host, String jobNetwork) {
        public Docker {
            notBlank(host, "docker.host");
            notBlank(jobNetwork, "docker.job-network");
        }
    }

    /**
     * Caller verification and job access settings.
     *
     * @param allowedCallers clients (per issuer/realm) whose service-account token is accepted in the
     *                       {@code X-Slm-Service-Authorization} header
     * @param systemCallers  clients (per issuer/realm) whose service account may create system jobs
     * @param adminRole      realm role (without "ROLE_" prefix) that may see all jobs of its own issuer
     * @param audience       audience the service-account token must contain
     */
    public record Security(List<ClientRef> allowedCallers, List<ClientRef> systemCallers, String adminRole,
                           String audience) {
        public Security {
            allowedCallers = allowedCallers == null ? List.of() : List.copyOf(allowedCallers);
            systemCallers = systemCallers == null ? List.of() : List.copyOf(systemCallers);
            notBlank(adminRole, "security.admin-role");
            notBlank(audience, "security.audience");
        }
    }

    /**
     * A Keycloak client identified by its issuer (realm URL) and client id. The issuer is stored without a trailing
     * "/".
     */
    public record ClientRef(String issuer, String clientId) {
        public ClientRef {
            notBlank(issuer, "security.client-ref.issuer");
            notBlank(clientId, "security.client-ref.client-id");
            issuer = Issuers.normalize(issuer);
        }

        /** True if {@code issuer} (normalised) and {@code clientId} (exact) match this reference. */
        public boolean matches(String issuer, String clientId) {
            return Issuers.same(this.issuer, issuer) && this.clientId.equals(clientId);
        }
    }

    private static void positive(long value, String property) {
        if (value <= 0) {
            throw new IllegalArgumentException(PREFIX + property + " must be > 0");
        }
    }

    private static void notNegative(long value, String property) {
        if (value < 0) {
            throw new IllegalArgumentException(PREFIX + property + " must be >= 0");
        }
    }

    private static void notBlank(String value, String property) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(PREFIX + property + " must not be blank");
        }
    }
}
