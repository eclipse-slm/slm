package org.eclipse.slm.ansible_service.service.app.config;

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

    public record Security(List<String> allowedCallerClients, List<String> systemClients, String adminRole) {
        public Security {
            allowedCallerClients = allowedCallerClients == null ? List.of() : List.copyOf(allowedCallerClients);
            systemClients = systemClients == null ? List.of() : List.copyOf(systemClients);
            notBlank(adminRole, "security.admin-role");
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
