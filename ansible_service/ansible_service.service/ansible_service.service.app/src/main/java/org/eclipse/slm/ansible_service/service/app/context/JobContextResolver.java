package org.eclipse.slm.ansible_service.service.app.context;

import org.eclipse.slm.ansible_service.api.model.AnsibleJobCreateRequest;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobErrorCode;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobTargetDTO;
import org.eclipse.slm.ansible_service.api.model.VaultSecretRef;
import org.eclipse.slm.ansible_service.service.app.targets.ExecutionTargets;
import org.eclipse.slm.ansible_service.service.app.targets.ExecutionTargetsRequest;
import org.eclipse.slm.common.credentials.model.CredentialDataKeyPair;
import org.eclipse.slm.common.credentials.model.CredentialDataUsernamePassword;
import org.eclipse.slm.common.credentials.persistence.VaultCredentialRepository;

import java.util.*;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Replaces the inventory helper: targets from resource management, secrets from Vault. No Consul access.
 * Hosts with the same name (NAT) are passed through unchanged, the InventoryBuilder handles them.
 *
 * <p>Errors are reported as {@link JobPreparationException} without cause, see {@link PreparationErrors}.
 *
 * <p><b>System jobs</b> read Vault with the service's admin client. Their caller-supplied refs ({@code secretRefs},
 * {@code repoCredentialRef}) may therefore only address the KV engines explicitly allowed by
 * {@code ansible-service.security.system-job-secret-engines} (fail closed: none by default). Callers of system jobs
 * must never pass user-controlled refs or repositories into a system job: the allowlist limits the engines, not the
 * paths within an allowed engine.
 */
public class JobContextResolver {

    static final String NO_MATCHING_TARGET_MESSAGE =
            "No matching execution target found for the requested connection types";

    /**
     * KV engines that caller-supplied refs (secretRefs, repoCredentialRef) must not address. Credentials are only
     * read via the credentialId that resource management returns for the target hosts; otherwise a caller could
     * use the ansible service as confused deputy to read any credential the job identity can access.
     */
    static final Set<String> BLOCKED_SECRET_ENGINES = Set.of(VaultCredentialRepository.VAULT_SECRET_ENGINE_NAME);

    /** Normalised engines that refs of system jobs may address; empty: system jobs must not carry refs. */
    private final Set<String> systemJobSecretEngines;

    /** System jobs must not carry any secret ref. */
    public JobContextResolver() {
        this(List.of());
    }

    /**
     * @param systemJobSecretEngines KV engines that refs of system jobs may address
     *                               ({@code ansible-service.security.system-job-secret-engines})
     */
    public JobContextResolver(Collection<String> systemJobSecretEngines) {
        var engines = new HashSet<String>();
        for (var engine : systemJobSecretEngines) {
            engines.add(normalizeEngine(engine));
        }
        this.systemJobSecretEngines = Set.copyOf(engines);
    }

    /** Resolves the context of a user job. */
    ResolvedJobContext resolve(AnsibleJobCreateRequest request,
                               Function<ExecutionTargetsRequest, ExecutionTargets> targetsLookup,
                               VaultSecretReader vault) {
        return resolve(request, targetsLookup, vault, false);
    }

    /**
     * @param systemJob whether the job is a system job: {@code vault} then has admin access and the refs of the
     *                  request are restricted to the allowed system job engines
     * @throws JobPreparationException {@link AnsibleJobErrorCode#INVALID_REQUEST} for a ref to a blocked or (system
     *                                 jobs) not allowed engine; {@link AnsibleJobErrorCode#RESOURCE_NOT_FOUND} if
     *                                 resource management returns no host for the requested connection types
     */
    public ResolvedJobContext resolve(AnsibleJobCreateRequest request,
                                      Function<ExecutionTargetsRequest, ExecutionTargets> targetsLookup,
                                      VaultSecretReader vault, boolean systemJob) {
        var action = request.action();
        var vars = request.vars() == null ? Map.<String, Object>of() : request.vars();
        var secretVars = request.secretVars() == null ? Map.<String, String>of() : request.secretVars();
        // Resource management rejects a blank serviceName with 400.
        var serviceName = request.serviceName() == null || request.serviceName().isBlank() ? null : request.serviceName();

        if (action.secretRefs() != null) {
            for (var ref : action.secretRefs()) {
                requireAllowedRef("Secret ref '" + ref.name() + "'", ref.engine(), ref.path(), systemJob);
            }
        }
        if (action.repoCredentialRef() != null) {
            requireAllowedRef("Repo credential ref", action.repoCredentialRef().engine(),
                    action.repoCredentialRef().path(), systemJob);
        }

        var requestTargets = request.targets() == null ? List.<AnsibleJobTargetDTO>of()
                : request.targets().stream().filter(t -> t != null && t.resourceId() != null).toList();
        var resourceIds = requestTargets.stream().map(AnsibleJobTargetDTO::resourceId).distinct().toList();
        ExecutionTargets targets = null;
        if (!requestTargets.isEmpty()) {
            try {
                var connectionTypes = action.connectionTypes() == null ? Set.<String>of() : action.connectionTypes();
                targets = targetsLookup.apply(new ExecutionTargetsRequest(requestTargets, serviceName, connectionTypes));
            } catch (RuntimeException e) {
                var errorCode = PreparationErrors.classifyTargetsLookup(e);
                var message = errorCode == AnsibleJobErrorCode.AUTHORIZATION_FAILED
                        ? PreparationErrors.AUTHORIZATION_FAILED_MESSAGE
                        : "Execution targets of resources " + resourceIds + " could not be resolved";
                throw new JobPreparationException(errorCode, message + " (" + PreparationErrors.describe(e) + ")");
            }
        }

        if (targets != null && (targets.hosts() == null || targets.hosts().isEmpty())) {
            // a job without hosts would "succeed" without doing anything
            throw new JobPreparationException(AnsibleJobErrorCode.RESOURCE_NOT_FOUND, NO_MATCHING_TARGET_MESSAGE);
        }

        var hosts = new ArrayList<ResolvedHost>();
        if (targets != null && targets.hosts() != null) {
            for (var host : targets.hosts()) {
                String username = host.username();
                String password = null;
                String privateKey = null;
                if (host.credentialId() != null) {
                    var credential = withSecretAccess("credential " + host.credentialId(), () -> vault.credential(host.credentialId()));
                    if (credential.getData() instanceof CredentialDataUsernamePassword up) {
                        // Credentials without username keep the username of resource management.
                        if (up.getUsername() != null && !up.getUsername().isBlank()) {
                            username = up.getUsername();
                        }
                        password = up.getPassword();
                    } else if (credential.getData() instanceof CredentialDataKeyPair kp) {
                        privateKey = kp.getPrivateKey();
                    }
                }
                hosts.add(new ResolvedHost(host.name(), host.resourceId(), host.groups(), host.connectionType(), host.port(),
                        username, password, privateKey, host.local()));
            }
        }

        Map<String, String> capabilitySecrets = Map.of();
        // jobs with several resources never get capability secrets, even if a (misbehaving) resource management
        // returns a ref
        if (targets != null && targets.capabilitySecrets() != null && resourceIds.size() == 1) {
            var ref = targets.capabilitySecrets();
            capabilitySecrets = withSecretAccess("capability secrets", () -> vault.kv(ref.engine(), ref.path())).orElse(Map.of());
        }

        var secretRefs = new LinkedHashMap<String, Map<String, String>>();
        if (action.secretRefs() != null) {
            for (var ref : action.secretRefs()) {
                var values = withSecretAccess("secret ref '" + ref.name() + "'", () -> vault.kv(ref.engine(), ref.path()))
                        .orElseThrow(() -> new JobPreparationException(AnsibleJobErrorCode.SECRET_ACCESS_DENIED,
                                "Secret ref '" + ref.name() + "' not found or not accessible"));
                secretRefs.put(ref.name(), values);
            }
        }

        String repoUsername = null;
        String repoPassword = null;
        if (action.repoCredentialRef() != null) {
            VaultSecretRef ref = action.repoCredentialRef();
            var values = withSecretAccess("repo credential", () -> vault.kv(ref.engine(), ref.path()))
                    .orElseThrow(() -> new JobPreparationException(AnsibleJobErrorCode.SECRET_ACCESS_DENIED,
                            "Repo credential not found or not accessible"));
            repoUsername = values.get("username");
            repoPassword = values.get("password");
        }

        return new ResolvedJobContext(
                resourceIds,
                serviceName,
                targets == null ? null : targets.capabilityServiceId(),
                targets == null || targets.serviceMeta() == null ? Map.of() : targets.serviceMeta(),
                hosts, capabilitySecrets, secretRefs, secretVars, vars, repoUsername, repoPassword);
    }

    /**
     * Rejects refs to blocked engines, path traversal (".." segments) that could reach a blocked engine and, for
     * system jobs, refs to engines that are not explicitly allowed.
     */
    private void requireAllowedRef(String what, String engine, String path, boolean systemJob) {
        if (engine == null || engine.isBlank() || path == null || path.isBlank()) {
            throw new JobPreparationException(AnsibleJobErrorCode.INVALID_REQUEST, what + " requires engine and path");
        }
        if (hasTraversalSegment(engine) || hasTraversalSegment(path)) {
            throw new JobPreparationException(AnsibleJobErrorCode.INVALID_REQUEST, what + " must not contain '.' or '..' segments");
        }
        var firstSegment = normalizeEngine(engine);
        if (BLOCKED_SECRET_ENGINES.contains(firstSegment)) {
            throw new JobPreparationException(AnsibleJobErrorCode.INVALID_REQUEST,
                    what + " must not reference the secrets engine '" + firstSegment + "'");
        }
        if (systemJob && !this.systemJobSecretEngines.contains(firstSegment)) {
            throw new JobPreparationException(AnsibleJobErrorCode.INVALID_REQUEST,
                    what + " must not reference the secrets engine '" + firstSegment + "' in system jobs");
        }
    }

    /** First path segment of {@code engine}, stripped and lower case. */
    private static String normalizeEngine(String engine) {
        return engine.strip().replaceAll("^/+", "").split("/", 2)[0].strip().toLowerCase(Locale.ROOT);
    }

    private static boolean hasTraversalSegment(String value) {
        return Arrays.stream(value.split("[/\\\\]")).map(String::strip).anyMatch(s -> s.equals("..") || s.equals("."));
    }

    private static <T> T withSecretAccess(String what, Supplier<T> supplier) {
        try {
            return supplier.get();
        } catch (JobPreparationException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new JobPreparationException(PreparationErrors.classifySecretAccess(e),
                    "Access to " + what + " failed (" + PreparationErrors.describe(e) + ")");
        }
    }
}
