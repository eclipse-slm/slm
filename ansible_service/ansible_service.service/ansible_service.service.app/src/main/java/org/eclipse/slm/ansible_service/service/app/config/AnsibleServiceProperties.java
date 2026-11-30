package org.eclipse.slm.ansible_service.service.app.config;

import org.eclipse.slm.ansible_service.service.app.security.Issuers;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.util.List;
import java.util.Objects;

/**
 * Configuration of the ansible_service ({@code ansible-service.*}).
 *
 * <p>The outer components may be {@code null} (e.g. in tests that only need one section); the nested records validate
 * themselves on construction and fail fast with an {@link IllegalArgumentException} naming the offending property.
 */
@ConfigurationProperties(prefix = "ansible-service")
public record AnsibleServiceProperties(Jobs jobs, Docker docker, Security security, Platform platform) {

    @ConstructorBinding
    public AnsibleServiceProperties {
    }

    /** Without platform description. */
    public AnsibleServiceProperties(Jobs jobs, Docker docker, Security security) {
        this(jobs, docker, security, null);
    }

    /**
     * Public, non-secret description of the platform, handed to playbooks as {@code slm.platform} (for
     * self-description). Every field is optional and omitted from the extravars when blank.
     */
    public record Platform(String hostname, String keycloakUrl, String resourceManagementUrl,
                           String serviceManagementUrl) {
        /** The set fields as {@code slm.platform} entries (camelCase keys), in a fixed order. */
        public java.util.Map<String, String> asVars() {
            var vars = new java.util.LinkedHashMap<String, String>();
            putIfSet(vars, "hostname", hostname);
            putIfSet(vars, "keycloakUrl", keycloakUrl);
            putIfSet(vars, "resourceManagementUrl", resourceManagementUrl);
            putIfSet(vars, "serviceManagementUrl", serviceManagementUrl);
            return vars;
        }

        private static void putIfSet(java.util.Map<String, String> vars, String key, String value) {
            if (value != null && !value.isBlank()) {
                vars.put(key, value.trim());
            }
        }
    }


    private static final String PREFIX = "ansible-service.";

    /** {@link #jobs()}, failing fast with a message naming the missing section. */
    public Jobs requireJobs() {
        return Objects.requireNonNull(this.jobs, PREFIX + "jobs must be configured");
    }

    /** {@link #docker()}, failing fast with a message naming the missing section. */
    public Docker requireDocker() {
        return Objects.requireNonNull(this.docker, PREFIX + "docker must be configured");
    }

    /** {@link #security()}, failing fast with a message naming the missing section. */
    public Security requireSecurity() {
        return Objects.requireNonNull(this.security, PREFIX + "security must be configured");
    }

    /**
     * Job execution settings.
     *
     * @param allowedImagePrefixes images a request may select in addition to {@code defaultImage}: an entry ending
     *                             with "/" is a namespace prefix (e.g. {@code ghcr.io/eclipse-slm/}), any other entry
     *                             is an exact repository that may be followed by a {@code :tag} or {@code @digest}
     *                             (e.g. {@code ghcr.io/eclipse-slm/ansible-ee-base}). Empty: only {@code defaultImage} is allowed.
     * @param maxTimeoutMinutes    upper bound of a request's {@code timeoutMinutes}
     * @param maxCpus              upper bound of a request's {@code resources.cpus}
     * @param maxMemoryMb          upper bound of a request's {@code resources.memoryMb}
     * @param maxQueued            number of accepted jobs that may wait for a free execution slot; further jobs are
     *                             rejected (HTTP 503)
     * @param maxConcurrentResolutions number of job contexts (resource management, Vault) resolved concurrently at job
     *                             creation; further submissions are rejected right away (HTTP 503) instead of queued
     * @param resolveTimeoutSeconds overall deadline of resolving a job's context at job creation; afterwards the
     *                             submission is rejected (HTTP 503). Callers' read timeouts must exceed it.
     */
    public record Jobs(
            int parallelism,
            int defaultTimeoutMinutes,
            String defaultImage,
            List<String> allowedImagePrefixes,
            double defaultCpus,
            long defaultMemoryMb,
            int containerUid,
            int containerGid,
            String repoCacheDir,
            @DefaultValue("240") int maxTimeoutMinutes,
            @DefaultValue("4.0") double maxCpus,
            @DefaultValue("8192") long maxMemoryMb,
            @DefaultValue("100") int maxQueued,
            @DefaultValue("16") int maxConcurrentResolutions,
            @DefaultValue("30") int resolveTimeoutSeconds,
            @DefaultValue("50") int maxAdditionalResources
    ) {
        // keep in sync with the @DefaultValue annotations above
        public static final int DEFAULT_MAX_TIMEOUT_MINUTES = 240;
        public static final double DEFAULT_MAX_CPUS = 4.0;
        public static final long DEFAULT_MAX_MEMORY_MB = 8192;
        public static final int DEFAULT_MAX_QUEUED = 100;
        public static final int DEFAULT_MAX_CONCURRENT_RESOLUTIONS = 16;
        public static final int DEFAULT_RESOLVE_TIMEOUT_SECONDS = 30;
        public static final int DEFAULT_MAX_ADDITIONAL_RESOURCES = 50;

        @ConstructorBinding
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
            positive(maxTimeoutMinutes, "jobs.max-timeout-minutes");
            if (!(maxCpus > 0) || Double.isInfinite(maxCpus)) {
                throw new IllegalArgumentException(PREFIX + "jobs.max-cpus must be > 0");
            }
            positive(maxMemoryMb, "jobs.max-memory-mb");
            positive(maxQueued, "jobs.max-queued");
            positive(maxConcurrentResolutions, "jobs.max-concurrent-resolutions");
            positive(resolveTimeoutSeconds, "jobs.resolve-timeout-seconds");
            positive(maxAdditionalResources, "jobs.max-additional-resources");
            if (defaultTimeoutMinutes > maxTimeoutMinutes) {
                throw new IllegalArgumentException(PREFIX + "jobs.default-timeout-minutes must be <= jobs.max-timeout-minutes");
            }
            if (defaultCpus > maxCpus) {
                throw new IllegalArgumentException(PREFIX + "jobs.default-cpus must be <= jobs.max-cpus");
            }
            if (defaultMemoryMb > maxMemoryMb) {
                throw new IllegalArgumentException(PREFIX + "jobs.default-memory-mb must be <= jobs.max-memory-mb");
            }
            allowedImagePrefixes = allowedImagePrefixes == null ? List.of() : List.copyOf(allowedImagePrefixes);
            for (var prefix : allowedImagePrefixes) {
                notBlank(prefix, "jobs.allowed-image-prefixes[]");
            }
        }

        /** Uses the default limits ({@code max-*} properties) and the default resolution limits. */
        public Jobs(int parallelism, int defaultTimeoutMinutes, String defaultImage, List<String> allowedImagePrefixes,
                    double defaultCpus, long defaultMemoryMb, int containerUid, int containerGid, String repoCacheDir) {
            this(parallelism, defaultTimeoutMinutes, defaultImage, allowedImagePrefixes, defaultCpus, defaultMemoryMb,
                    containerUid, containerGid, repoCacheDir, DEFAULT_MAX_TIMEOUT_MINUTES, DEFAULT_MAX_CPUS,
                    DEFAULT_MAX_MEMORY_MB, DEFAULT_MAX_QUEUED);
        }

        /** Uses the default resolution limits ({@code max-concurrent-resolutions}, {@code resolve-timeout-seconds}). */
        public Jobs(int parallelism, int defaultTimeoutMinutes, String defaultImage, List<String> allowedImagePrefixes,
                    double defaultCpus, long defaultMemoryMb, int containerUid, int containerGid, String repoCacheDir,
                    int maxTimeoutMinutes, double maxCpus, long maxMemoryMb, int maxQueued) {
            this(parallelism, defaultTimeoutMinutes, defaultImage, allowedImagePrefixes, defaultCpus, defaultMemoryMb,
                    containerUid, containerGid, repoCacheDir, maxTimeoutMinutes, maxCpus, maxMemoryMb, maxQueued,
                    DEFAULT_MAX_CONCURRENT_RESOLUTIONS, DEFAULT_RESOLVE_TIMEOUT_SECONDS);
        }

        /** Uses the default {@code max-additional-resources}. */
        public Jobs(int parallelism, int defaultTimeoutMinutes, String defaultImage, List<String> allowedImagePrefixes,
                    double defaultCpus, long defaultMemoryMb, int containerUid, int containerGid, String repoCacheDir,
                    int maxTimeoutMinutes, double maxCpus, long maxMemoryMb, int maxQueued,
                    int maxConcurrentResolutions, int resolveTimeoutSeconds) {
            this(parallelism, defaultTimeoutMinutes, defaultImage, allowedImagePrefixes, defaultCpus, defaultMemoryMb,
                    containerUid, containerGid, repoCacheDir, maxTimeoutMinutes, maxCpus, maxMemoryMb, maxQueued,
                    maxConcurrentResolutions, resolveTimeoutSeconds, DEFAULT_MAX_ADDITIONAL_RESOURCES);
        }

        /**
         * Whether a job may run {@code image}: the default image, an exact repository entry (optionally followed by
         * {@code :tag} or {@code @digest}) or an image below a namespace entry ending with "/".
         */
        public boolean isImageAllowed(String image) {
            if (image == null || image.isBlank() || image.chars().anyMatch(c -> c <= ' ' || c == 0x7f)) {
                return false;
            }
            if (image.equals(this.defaultImage)) {
                return true;
            }
            for (var entry : this.allowedImagePrefixes) {
                if (entry.endsWith("/")) {
                    if (image.length() > entry.length() && image.startsWith(entry)) {
                        return true;
                    }
                } else if (image.equals(entry) || image.startsWith(entry + ":") || image.startsWith(entry + "@")) {
                    return true;
                }
            }
            return false;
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
     *                       Besides explicit pairs, the convention {@code allowedIssuers} x {@code allowedClientIds}
     *                       adds one pair per issuer and client id (a tenant is added by listing its issuer only).
     *                       The resulting {@code allowedCallers()} contains the explicit pairs plus the expansion.
     * @param systemCallers  clients (per issuer/realm) whose service account may create system jobs
     * @param adminRole      realm role (without "ROLE_" prefix) that may see all jobs of its own issuer
     * @param audience       audience the service-account token must contain
     * @param systemJobSecretEngines Vault KV engines that the caller-supplied refs ({@code secretRefs},
     *                       {@code repoCredentialRef}) of system jobs may address. System jobs read Vault with the
     *                       service's admin client, so this list fails closed: empty (default) means system jobs must
     *                       not carry any such ref. The {@code credentials} engine stays blocked even if listed.
     * @param callerSecretEngines Vault KV engines whose refs ({@code secretRefs}, {@code repoCredentialRef}) of user
     *                       jobs are read with the service's admin client instead of the user's own Vault identity.
     *                       Needed for data the platform keeps for all users, e.g. the registry credentials of the
     *                       service repositories ({@code service-repositories}): users have no Vault policy for them.
     *                       Refs can only be sent by the allowed callers (service token). Default
     *                       {@code service-repositories}; the {@code credentials} engine stays blocked even if listed.
     * @param allowedIssuers issuers (realm URLs) of all tenants whose {@code allowedClientIds} may create jobs
     * @param allowedClientIds client ids allowed for every issuer of {@code allowedIssuers}; defaults to
     *                       {@link #DEFAULT_CALLER_CLIENT_IDS} if issuers are given but no client ids
     * @param secretOutputPrefixes Vault locations ({@code <engine>} or {@code <engine>/<prefix>}) that a job's
     *                       {@code secretOutputPath} must lie under. Empty means no job may use the secret output
     *                       channel (fail closed). The {@code credentials} engine stays blocked even if listed.
     */
    public record Security(List<ClientRef> allowedCallers, List<ClientRef> systemCallers, String adminRole,
                           String audience, List<String> systemJobSecretEngines, List<String> secretOutputPrefixes,
                           List<String> allowedIssuers, List<String> allowedClientIds,
                           List<String> callerSecretEngines) {
        /** Engines read with the admin client for user jobs if not configured. */
        public static final List<String> DEFAULT_CALLER_SECRET_ENGINES = List.of("service-repositories");

        /** Client ids of the SLM services that create jobs. */
        public static final List<String> DEFAULT_CALLER_CLIENT_IDS = List.of("resource_management", "service_management");

        /** Without secret output prefixes (the secret output channel is disabled). */
        public Security(List<ClientRef> allowedCallers, List<ClientRef> systemCallers, String adminRole,
                        String audience, List<String> systemJobSecretEngines) {
            this(allowedCallers, systemCallers, adminRole, audience, systemJobSecretEngines, null);
        }

        /** Without per-issuer caller convention. */
        public Security(List<ClientRef> allowedCallers, List<ClientRef> systemCallers, String adminRole,
                        String audience, List<String> systemJobSecretEngines, List<String> secretOutputPrefixes) {
            this(allowedCallers, systemCallers, adminRole, audience, systemJobSecretEngines, secretOutputPrefixes,
                    null, null, null);
        }

        /** Without caller secret engines (default {@link #DEFAULT_CALLER_SECRET_ENGINES}). */
        public Security(List<ClientRef> allowedCallers, List<ClientRef> systemCallers, String adminRole,
                        String audience, List<String> systemJobSecretEngines, List<String> secretOutputPrefixes,
                        List<String> allowedIssuers, List<String> allowedClientIds) {
            this(allowedCallers, systemCallers, adminRole, audience, systemJobSecretEngines, secretOutputPrefixes,
                    allowedIssuers, allowedClientIds, null);
        }

        @org.springframework.boot.context.properties.bind.ConstructorBinding
        public Security {
            secretOutputPrefixes = secretOutputPrefixes == null ? List.of() : List.copyOf(secretOutputPrefixes);
            for (var prefix : secretOutputPrefixes) {
                notBlank(prefix, "security.secret-output-prefixes[]");
            }
            allowedIssuers = allowedIssuers == null ? List.of() : List.copyOf(allowedIssuers);
            for (var issuer : allowedIssuers) {
                notBlank(issuer, "security.allowed-issuers[]");
            }
            allowedClientIds = allowedClientIds == null
                    ? (allowedIssuers.isEmpty() ? List.of() : DEFAULT_CALLER_CLIENT_IDS)
                    : List.copyOf(allowedClientIds);
            for (var clientId : allowedClientIds) {
                notBlank(clientId, "security.allowed-client-ids[]");
            }
            var callers = new java.util.LinkedHashSet<ClientRef>(allowedCallers == null ? List.of() : allowedCallers);
            for (var issuer : allowedIssuers) {
                for (var clientId : allowedClientIds) {
                    callers.add(new ClientRef(issuer, clientId));
                }
            }
            allowedCallers = List.copyOf(callers);
            systemCallers = systemCallers == null ? List.of() : List.copyOf(systemCallers);
            notBlank(adminRole, "security.admin-role");
            notBlank(audience, "security.audience");
            systemJobSecretEngines = systemJobSecretEngines == null ? List.of() : List.copyOf(systemJobSecretEngines);
            for (var engine : systemJobSecretEngines) {
                notBlank(engine, "security.system-job-secret-engines[]");
            }
            callerSecretEngines = callerSecretEngines == null ? DEFAULT_CALLER_SECRET_ENGINES : List.copyOf(callerSecretEngines);
            for (var engine : callerSecretEngines) {
                notBlank(engine, "security.caller-secret-engines[]");
            }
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
