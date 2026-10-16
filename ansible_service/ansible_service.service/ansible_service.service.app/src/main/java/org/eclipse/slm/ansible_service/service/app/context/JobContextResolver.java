package org.eclipse.slm.ansible_service.service.app.context;

import org.eclipse.slm.ansible_service.api.model.AnsibleJobCreateRequest;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobErrorCode;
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
 */
public class JobContextResolver {

    /**
     * KV engines that caller-supplied refs (secretRefs, repoCredentialRef) must not address. Credentials are only
     * read via the credentialId that resource management returns for the target hosts; otherwise a caller could
     * use the ansible service as confused deputy to read any credential the job identity can access.
     */
    static final Set<String> BLOCKED_SECRET_ENGINES = Set.of(VaultCredentialRepository.VAULT_SECRET_ENGINE_NAME);

    public ResolvedJobContext resolve(AnsibleJobCreateRequest request,
                                      Function<ExecutionTargetsRequest, ExecutionTargets> targetsLookup,
                                      VaultSecretReader vault) {
        var action = request.action();
        var vars = request.vars() == null ? Map.<String, Object>of() : request.vars();
        var secretVars = request.secretVars() == null ? Map.<String, String>of() : request.secretVars();
        // Resource management rejects a blank serviceName with 400.
        var serviceName = request.serviceName() == null || request.serviceName().isBlank() ? null : request.serviceName();

        if (action.secretRefs() != null) {
            for (var ref : action.secretRefs()) {
                requireAllowedRef("Secret ref '" + ref.name() + "'", ref.engine(), ref.path());
            }
        }
        if (action.repoCredentialRef() != null) {
            requireAllowedRef("Repo credential ref", action.repoCredentialRef().engine(), action.repoCredentialRef().path());
        }

        ExecutionTargets targets = null;
        if (request.resourceId() != null) {
            try {
                var connectionTypes = action.connectionTypes() == null ? Set.<String>of() : action.connectionTypes();
                targets = targetsLookup.apply(new ExecutionTargetsRequest(request.resourceId(), serviceName, connectionTypes));
            } catch (RuntimeException e) {
                var errorCode = PreparationErrors.classifyTargetsLookup(e);
                var message = errorCode == AnsibleJobErrorCode.AUTHORIZATION_FAILED
                        ? PreparationErrors.AUTHORIZATION_FAILED_MESSAGE
                        : "Execution targets of resource '" + request.resourceId() + "' could not be resolved";
                throw new JobPreparationException(errorCode, message + " (" + PreparationErrors.describe(e) + ")");
            }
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
        if (targets != null && targets.capabilitySecrets() != null) {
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
                request.resourceId(),
                serviceName,
                targets == null ? null : targets.capabilityServiceId(),
                targets == null || targets.serviceMeta() == null ? Map.of() : targets.serviceMeta(),
                hosts, capabilitySecrets, secretRefs, secretVars, vars, repoUsername, repoPassword);
    }

    /** Rejects refs to blocked engines and path traversal (".." segments) that could reach a blocked engine. */
    private static void requireAllowedRef(String what, String engine, String path) {
        if (engine == null || engine.isBlank() || path == null || path.isBlank()) {
            throw new JobPreparationException(AnsibleJobErrorCode.INVALID_REQUEST, what + " requires engine and path");
        }
        if (hasTraversalSegment(engine) || hasTraversalSegment(path)) {
            throw new JobPreparationException(AnsibleJobErrorCode.INVALID_REQUEST, what + " must not contain '.' or '..' segments");
        }
        var firstSegment = engine.strip().replaceAll("^/+", "").split("/", 2)[0].strip().toLowerCase(Locale.ROOT);
        if (BLOCKED_SECRET_ENGINES.contains(firstSegment)) {
            throw new JobPreparationException(AnsibleJobErrorCode.INVALID_REQUEST,
                    what + " must not reference the secrets engine '" + firstSegment + "'");
        }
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
