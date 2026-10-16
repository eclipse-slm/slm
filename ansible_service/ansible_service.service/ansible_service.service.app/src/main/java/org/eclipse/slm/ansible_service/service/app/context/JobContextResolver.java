package org.eclipse.slm.ansible_service.service.app.context;

import org.eclipse.slm.ansible_service.api.model.AnsibleJobCreateRequest;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobErrorCode;
import org.eclipse.slm.ansible_service.api.model.VaultSecretRef;
import org.eclipse.slm.ansible_service.service.app.targets.ExecutionTargets;
import org.eclipse.slm.ansible_service.service.app.targets.ExecutionTargetsRequest;
import org.eclipse.slm.common.credentials.model.CredentialDataKeyPair;
import org.eclipse.slm.common.credentials.model.CredentialDataUsernamePassword;
import org.eclipse.slm.common.restclient.feign.FeignResponseException;

import java.util.*;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Replaces the inventory helper: targets from resource management, secrets from Vault. No Consul access.
 * Hosts with the same name (NAT) are passed through unchanged, the InventoryBuilder handles them.
 */
public class JobContextResolver {

    public ResolvedJobContext resolve(AnsibleJobCreateRequest request,
                                      Function<ExecutionTargetsRequest, ExecutionTargets> targetsLookup,
                                      VaultSecretReader vault) {
        var action = request.action();
        var vars = request.vars() == null ? Map.<String, Object>of() : request.vars();
        var secretVars = request.secretVars() == null ? Map.<String, String>of() : request.secretVars();
        // Resource management rejects a blank serviceName with 400.
        var serviceName = request.serviceName() == null || request.serviceName().isBlank() ? null : request.serviceName();

        ExecutionTargets targets = null;
        if (request.resourceId() != null) {
            try {
                var connectionTypes = action.connectionTypes() == null ? Set.<String>of() : action.connectionTypes();
                targets = targetsLookup.apply(new ExecutionTargetsRequest(request.resourceId(), serviceName, connectionTypes));
            } catch (RuntimeException e) {
                var errorCode = isInvalidRequest(e) ? AnsibleJobErrorCode.INVALID_REQUEST : AnsibleJobErrorCode.RESOURCE_NOT_FOUND;
                throw new JobPreparationException(errorCode,
                        "Execution targets of resource '" + request.resourceId() + "' could not be resolved", e);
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
                        username = up.getUsername();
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
                                "Secret ref '" + ref.name() + "' not found or not accessible", null));
                secretRefs.put(ref.name(), values);
            }
        }

        String repoUsername = null;
        String repoPassword = null;
        if (action.repoCredentialRef() != null) {
            VaultSecretRef ref = action.repoCredentialRef();
            var values = withSecretAccess("repo credential", () -> vault.kv(ref.engine(), ref.path()))
                    .orElseThrow(() -> new JobPreparationException(AnsibleJobErrorCode.SECRET_ACCESS_DENIED,
                            "Repo credential not found or not accessible", null));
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

    /** RM answers 400 (invalid request) and 422 (resource without address) for requests that can never succeed. */
    private static boolean isInvalidRequest(Throwable error) {
        var seen = Collections.newSetFromMap(new IdentityHashMap<Throwable, Boolean>());
        for (var t = error; t != null && seen.add(t); t = t.getCause()) {
            if (t instanceof FeignResponseException feign) {
                var status = feign.getStatusCode();
                return status == 400 || status == 422;
            }
        }
        return false;
    }

    private static <T> T withSecretAccess(String what, Supplier<T> supplier) {
        try {
            return supplier.get();
        } catch (JobPreparationException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new JobPreparationException(AnsibleJobErrorCode.SECRET_ACCESS_DENIED, "Access to " + what + " failed", e);
        }
    }
}
