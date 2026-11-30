package org.eclipse.slm.ansible_service.service.app.workspace;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.eclipse.slm.ansible_service.service.app.config.AnsibleServiceProperties;
import org.eclipse.slm.ansible_service.service.app.context.ResolvedJobContext;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Writes env/extravars as YAML (flow style, i.e. JSON-compatible) in which every string value is tagged
 * {@code !unsafe}: Ansible must never template caller- or data-controlled strings ({@code {{ ... }}} in a variable
 * value would otherwise be evaluated, including lookups, when the variable is used). Mapping keys are plain.
 * Non-string scalars keep their type. Caller variables must not use the reserved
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

    private final Map<String, String> platform;

    public ExtraVarsBuilder() {
        this(null);
    }

    /** @param platform non-secret {@code slm.platform} entries; {@code null} or empty for none */
    public ExtraVarsBuilder(AnsibleServiceProperties.Platform platform) {
        this.platform = platform == null ? Map.of() : platform.asVars();
    }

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
        if (!platform.isEmpty()) slm.put("platform", platform);

        var secrets = new LinkedHashMap<String, Object>();
        secrets.put("capability", context.capabilitySecrets());
        secrets.put("params", context.secretVars());
        secrets.put("refs", context.secretRefs());

        var extravars = new LinkedHashMap<String, Object>(context.vars());
        extravars.put("slm", slm);
        extravars.put("slm_secrets", secrets);

        try {
            var out = new StringBuilder();
            writeYaml(JSON.valueToTree(extravars), out);
            bundle.file("env/extravars", out.append('\n').toString(), 0600);
        } catch (Exception e) {
            throw new IllegalStateException("Cannot write extravars", e);
        }
    }

    /** Flow-style YAML (valid JSON apart from the {@code !unsafe} tags); strings are JSON-escaped double-quoted scalars. */
    static void writeYaml(JsonNode node, StringBuilder out) throws JsonProcessingException {
        if (node.isObject()) {
            out.append('{');
            var first = true;
            for (var it = node.fields(); it.hasNext(); ) {
                var field = it.next();
                if (!first) out.append(", ");
                first = false;
                out.append(JSON.writeValueAsString(field.getKey())).append(": ");
                writeYaml(field.getValue(), out);
            }
            out.append('}');
        } else if (node.isArray()) {
            out.append('[');
            var first = true;
            for (var element : node) {
                if (!first) out.append(", ");
                first = false;
                writeYaml(element, out);
            }
            out.append(']');
        } else if (node.isTextual()) {
            out.append("!unsafe ").append(JSON.writeValueAsString(node.asText()));
        } else {
            out.append(JSON.writeValueAsString(node));
        }
    }
}
