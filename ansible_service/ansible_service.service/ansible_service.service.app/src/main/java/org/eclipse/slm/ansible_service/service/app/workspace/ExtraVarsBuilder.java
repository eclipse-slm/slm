package org.eclipse.slm.ansible_service.service.app.workspace;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.eclipse.slm.ansible_service.service.app.context.ResolvedJobContext;

import java.util.LinkedHashMap;
import java.util.Set;
import java.util.UUID;

/** Writes env/extravars (JSON is valid YAML for ansible-runner). */
public class ExtraVarsBuilder {

    static final Set<String> RESERVED = Set.of("slm", "slm_secrets");

    private static final ObjectMapper JSON = new ObjectMapper();

    public void write(UUID jobId, ResolvedJobContext context, WorkspaceBundle bundle) {
        for (var key : context.vars().keySet()) {
            if (RESERVED.contains(key)) {
                throw new IllegalArgumentException("Variable name '" + key + "' is reserved");
            }
        }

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
