package org.eclipse.slm.ansible_service.service.app.context;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Everything needed to run a job, with all secrets resolved. {@code hosts} holds the hosts of the primary resource
 * ({@code resourceId}) and of all {@code additionalResourceIds}. Null collections are normalised to empty,
 * all collections are unmodifiable copies (null values are kept). {@link #toString()} never prints secret
 * values: secret maps and vars are printed as key sets, repoPassword is redacted.
 */
public record ResolvedJobContext(
        UUID resourceId,
        String serviceName,
        UUID capabilityServiceId,
        Map<String, String> serviceMeta,
        List<ResolvedHost> hosts,
        Map<String, String> capabilitySecrets,
        Map<String, Map<String, String>> secretRefs,
        Map<String, String> secretVars,
        Map<String, Object> vars,
        String repoUsername,
        String repoPassword,
        List<UUID> additionalResourceIds
) {
    /** Context without additional resources. */
    public ResolvedJobContext(UUID resourceId, String serviceName, UUID capabilityServiceId,
                              Map<String, String> serviceMeta, List<ResolvedHost> hosts,
                              Map<String, String> capabilitySecrets, Map<String, Map<String, String>> secretRefs,
                              Map<String, String> secretVars, Map<String, Object> vars, String repoUsername,
                              String repoPassword) {
        this(resourceId, serviceName, capabilityServiceId, serviceMeta, hosts, capabilitySecrets, secretRefs,
                secretVars, vars, repoUsername, repoPassword, null);
    }

    public ResolvedJobContext {
        additionalResourceIds = additionalResourceIds == null ? List.of()
                : Collections.unmodifiableList(new ArrayList<>(additionalResourceIds));
        serviceMeta = copy(serviceMeta);
        hosts = hosts == null ? List.of() : Collections.unmodifiableList(new ArrayList<>(hosts));
        capabilitySecrets = copy(capabilitySecrets);
        var refs = new LinkedHashMap<String, Map<String, String>>();
        if (secretRefs != null) {
            secretRefs.forEach((k, v) -> refs.put(k, copy(v)));
        }
        secretRefs = Collections.unmodifiableMap(refs);
        secretVars = copy(secretVars);
        vars = copy(vars);
    }

    private static <V> Map<String, V> copy(Map<String, V> map) {
        return map == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(map));
    }

    /** All non-null secret values, used to build the SecretMasker. */
    public List<String> allSecretValues() {
        var values = new ArrayList<String>();
        this.hosts.stream().filter(Objects::nonNull).forEach(h -> {
            values.add(h.password());
            values.add(h.privateKey());
        });
        values.addAll(this.capabilitySecrets.values());
        this.secretRefs.values().forEach(m -> values.addAll(m.values()));
        values.addAll(this.secretVars.values());
        values.add(this.repoPassword);
        values.removeIf(Objects::isNull);
        return values;
    }

    @Override
    public String toString() {
        var refKeys = new LinkedHashMap<String, Object>();
        this.secretRefs.forEach((k, v) -> refKeys.put(k, v.keySet()));
        return "ResolvedJobContext[resourceId=" + this.resourceId + ", serviceName=" + this.serviceName
                + ", capabilityServiceId=" + this.capabilityServiceId + ", serviceMeta=" + this.serviceMeta
                + ", hosts=" + this.hosts + ", capabilitySecrets=" + this.capabilitySecrets.keySet()
                + ", secretRefs=" + refKeys + ", secretVars=" + this.secretVars.keySet()
                + ", vars=" + this.vars.keySet() + ", repoUsername=" + this.repoUsername
                + ", repoPassword=" + ResolvedHost.redact(this.repoPassword)
                + ", additionalResourceIds=" + this.additionalResourceIds + "]";
    }
}
