package org.eclipse.slm.ansible_service.service.app.context;

import java.util.List;
import java.util.Map;
import java.util.UUID;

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
        String repoPassword
) {
    /** All secret values, used to build the SecretMasker. */
    public List<String> allSecretValues() {
        var values = new java.util.ArrayList<String>();
        hosts.forEach(h -> { values.add(h.password()); values.add(h.privateKey()); });
        values.addAll(capabilitySecrets.values());
        secretRefs.values().forEach(m -> values.addAll(m.values()));
        values.addAll(secretVars.values());
        values.add(repoPassword);
        return values;
    }
}
