package org.eclipse.slm.ansible_service.api.model;

import java.util.Map;
import java.util.UUID;

/**
 * Request to create a job.
 *
 * <p>{@code secretOutputPath} (optional) is the Vault KV location {@code <engine>/<path>} to which the service writes
 * the secrets a playbook returns under the reserved {@code set_stats} key {@code slm_secret_outputs} (a map of names
 * to string values) once the job succeeded. It must be a relative path without {@code .} / {@code ..} segments under
 * an engine/prefix the service allows ({@code credentials} is never allowed). The secrets never appear in
 * {@code artifactData}, events, logs or API responses. A playbook that returns {@code slm_secret_outputs} for a job
 * without {@code secretOutputPath} fails with {@link AnsibleJobErrorCode#SECRET_OUTPUT_NOT_CONFIGURED}.
 */
public record AnsibleJobCreateRequest(
        AnsibleActionDTO action,
        UUID resourceId,
        String serviceName,
        Map<String, Object> vars,
        Map<String, String> secretVars,
        JobCorrelation correlation,
        String secretOutputPath
) {

    /** Request without secret output channel. */
    public AnsibleJobCreateRequest(AnsibleActionDTO action, UUID resourceId, String serviceName,
                                   Map<String, Object> vars, Map<String, String> secretVars,
                                   JobCorrelation correlation) {
        this(action, resourceId, serviceName, vars, secretVars, correlation, null);
    }

    @Override
    public String toString() {
        return "AnsibleJobCreateRequest[action=" + action + ", resourceId=" + resourceId
                + ", serviceName=" + serviceName + ", vars=" + vars
                + ", secretVars=" + (secretVars == null ? null : secretVars.keySet())
                + ", correlation=" + correlation + ", secretOutputPath=" + secretOutputPath + "]";
    }
}
