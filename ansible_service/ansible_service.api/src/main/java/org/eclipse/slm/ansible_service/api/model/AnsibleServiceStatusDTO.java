package org.eclipse.slm.ansible_service.api.model;

import java.util.Map;

/**
 * Job counts of the caller's issuer and the configuration. {@code jobCounts} contains every status.
 * {@code playbookContract} is the playbook contract version the service supports (see
 * {@link org.eclipse.slm.ansible_service.api.PlaybookContract}).
 */
public record AnsibleServiceStatusDTO(
        Map<AnsibleJobStatus, Long> jobCounts,
        long failedLast24h,
        long runningJobs,
        long queuedJobs,
        AnsibleServiceConfigDTO config,
        String playbookContract
) {
}
