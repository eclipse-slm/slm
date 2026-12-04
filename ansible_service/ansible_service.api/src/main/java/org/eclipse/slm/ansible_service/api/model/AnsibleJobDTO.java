package org.eclipse.slm.ansible_service.api.model;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * A job of the ansible_service.
 *
 * @param logsPurgedAt     when the log retention removed the log of this finished job (log text and event output);
 *                         {@code null} while the log is available. The job itself and its events are never removed.
 * @param logRetentionDays log retention (in whole days) that applied when the log was removed; {@code null} if the log
 *                         was not removed
 */
public record AnsibleJobDTO(
        UUID id,
        String owner,
        AnsibleJobStatus status,
        AnsibleJobErrorCode errorCode,
        String errorMessage,
        JobCorrelation correlation,
        List<UUID> resourceIds,
        String serviceName,
        String repo,
        String ref,
        String playbook,
        String image,
        Instant createdAt,
        Instant startedAt,
        Instant finishedAt,
        Map<String, Object> artifactData,
        Map<String, HostRecap> recap,
        Instant logsPurgedAt,
        Long logRetentionDays
) {

    /** Job whose log was not removed (kept for existing callers). */
    public AnsibleJobDTO(UUID id, String owner, AnsibleJobStatus status, AnsibleJobErrorCode errorCode,
                         String errorMessage, JobCorrelation correlation, List<UUID> resourceIds, String serviceName,
                         String repo, String ref, String playbook, String image, Instant createdAt, Instant startedAt,
                         Instant finishedAt, Map<String, Object> artifactData, Map<String, HostRecap> recap) {
        this(id, owner, status, errorCode, errorMessage, correlation, resourceIds, serviceName, repo, ref, playbook,
                image, createdAt, startedAt, finishedAt, artifactData, recap, null, null);
    }
}
