package org.eclipse.slm.ansible_service.api.model;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

public record AnsibleJobDTO(
        UUID id,
        String owner,
        AnsibleJobStatus status,
        AnsibleJobErrorCode errorCode,
        String errorMessage,
        JobCorrelation correlation,
        UUID resourceId,
        String serviceName,
        String repo,
        String ref,
        String playbook,
        String image,
        Instant createdAt,
        Instant startedAt,
        Instant finishedAt,
        Map<String, Object> artifactData,
        Map<String, HostRecap> recap
) {
}
