package org.eclipse.slm.ansible_service.api.model;

import java.util.List;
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
 *
 * <p>{@code additionalResourceIds} (optional) are further resources the job targets besides {@code resourceId}
 * (e.g. cluster members for create/scale/delete). The inventory then contains the hosts of the primary resource and
 * of all additional ones. Besides {@code all}, the groups {@code slm_primary} (hosts of {@code resourceId}) and
 * {@code slm_additional} (hosts of the additional resources) exist, so playbooks can address them. Without
 * additional resources neither group is written. At most {@code ansible-service.jobs.max-additional-resources}
 * (default 50) entries, no null entries; more is rejected with 400 {@link AnsibleJobErrorCode#INVALID_REQUEST}.
 * Capability secrets of {@code serviceName} are not resolved for jobs with additional resources.
 */
public record AnsibleJobCreateRequest(
        AnsibleActionDTO action,
        UUID resourceId,
        String serviceName,
        Map<String, Object> vars,
        Map<String, String> secretVars,
        JobCorrelation correlation,
        String secretOutputPath,
        List<UUID> additionalResourceIds
) {

    /** Request without additional resources. */
    public AnsibleJobCreateRequest(AnsibleActionDTO action, UUID resourceId, String serviceName,
                                   Map<String, Object> vars, Map<String, String> secretVars,
                                   JobCorrelation correlation, String secretOutputPath) {
        this(action, resourceId, serviceName, vars, secretVars, correlation, secretOutputPath, null);
    }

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
                + ", correlation=" + correlation + ", secretOutputPath=" + secretOutputPath
                + ", additionalResourceIds=" + additionalResourceIds + "]";
    }
}
