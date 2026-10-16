package org.eclipse.slm.ansible_service.service.app.workspace;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.eclipse.slm.ansible_service.service.app.context.ResolvedJobContext;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Writes env/extravars (JSON is valid YAML for ansible-runner). Caller variables must not use the reserved
 * names {@code slm}/{@code slm_secrets}, names starting with {@code ansible_} (connection/become settings,
 * extravars have the highest precedence), {@code inventory_} or {@code playbook_}, or Ansible magic variables.
 */
public class ExtraVarsBuilder {

    static final Set<String> RESERVED = Set.of("slm", "slm_secrets");

    /** Ansible magic / special variables a caller must not override via extravars. */
    static final Set<String> ANSIBLE_MAGIC = Set.of("hostvars", "groups", "group_names", "inventory_hostname",
            "inventory_hostname_short", "inventory_dir", "inventory_file", "playbook_dir", "role_path", "omit",
            "environment", "vars", "play_hosts", "role_name", "role_names");

    /** Name prefixes reserved by Ansible (connection settings and inventory/playbook magic variables). */
    static final List<String> ANSIBLE_PREFIXES = List.of("ansible_", "inventory_", "playbook_");

    private static final ObjectMapper JSON = new ObjectMapper();

    /**
     * Rejects caller variable names that are reserved (see class comment). Shared by the request validation at create
     * time and {@link #write}.
     *
     * @throws IllegalArgumentException naming the first reserved variable
     */
    public static void validateVariableNames(Collection<String> names) {
        for (var key : names) {
            if (RESERVED.contains(key)) {
                throw new IllegalArgumentException("Variable name '" + key + "' is reserved");
            }
            if (ANSIBLE_PREFIXES.stream().anyMatch(key::startsWith) || ANSIBLE_MAGIC.contains(key)) {
                throw new IllegalArgumentException("Variable name '" + key + "' is reserved by Ansible");
            }
        }
    }

    public void write(UUID jobId, ResolvedJobContext context, WorkspaceBundle bundle) {
        validateVariableNames(context.vars().keySet());

        var slm = new LinkedHashMap<String, Object>();
        slm.put("job_id", jobId.toString());
        if (context.resourceId() != null) slm.put("resource_id", context.resourceId().toString());
        if (context.serviceName() != null) slm.put("service_name", context.serviceName());
        if (context.capabilityServiceId() != null) slm.put("capability_service_id", context.capabilityServiceId().toString());
        slm.put("service_meta", context.serviceMeta());

        var secrets = new LinkedHashMap<String, Object>();
        secrets.put("capability", context.capabilitySecrets());
        secrets.put("params", context.secretVars());
        secrets.put("refs", context.secretRefs());

        var extravars = new LinkedHashMap<String, Object>(context.vars());
        extravars.put("slm", slm);
        extravars.put("slm_secrets", secrets);

        try {
            bundle.file("env/extravars", JSON.writeValueAsString(extravars), 0600);
        } catch (Exception e) {
            throw new IllegalStateException("Cannot write extravars", e);
        }
    }
}
