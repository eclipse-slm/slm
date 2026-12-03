package org.eclipse.slm.ansible_service.api.model;

import java.util.List;
import java.util.Map;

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
 * <p>{@code targets} (optional) are the resources the job runs on, in order; the job is linked to all of them. Each
 * entry may carry extra inventory {@code groups} for its host(s). Besides {@code all}, every host is in the group of its
 * connection type, its tag groups and the groups given here, so playbooks can address them. A job without targets runs
 * on localhost only. At most {@code ansible-service.jobs.max-resources} (default 50) entries, no null entries or
 * duplicate resources, and {@code action.connectionTypes} must not be empty; otherwise 400
 * {@link AnsibleJobErrorCode#INVALID_REQUEST}. Capability secrets of {@code serviceName} are only resolved for
 * exactly one target. The ids are available to playbooks as {@code slm.resource_ids} (request order).
 */
public record AnsibleJobCreateRequest(
        AnsibleActionDTO action,
        List<AnsibleJobTargetDTO> targets,
        String serviceName,
        Map<String, Object> vars,
        Map<String, String> secretVars,
        JobCorrelation correlation,
        String secretOutputPath
) {

    /** Request without secret output channel. */
    public AnsibleJobCreateRequest(AnsibleActionDTO action, List<AnsibleJobTargetDTO> targets, String serviceName,
                                   Map<String, Object> vars, Map<String, String> secretVars,
                                   JobCorrelation correlation) {
        this(action, targets, serviceName, vars, secretVars, correlation, null);
    }

    @Override
    public String toString() {
        return "AnsibleJobCreateRequest[action=" + action + ", targets=" + targets
                + ", serviceName=" + serviceName + ", vars=" + vars
                + ", secretVars=" + (secretVars == null ? null : secretVars.keySet())
                + ", correlation=" + correlation + ", secretOutputPath=" + secretOutputPath + "]";
    }
}
