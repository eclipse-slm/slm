package org.eclipse.slm.ansible_service.service.app.jobs;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.eclipse.slm.ansible_service.api.messaging.AnsibleJobEventMessage;
import org.eclipse.slm.ansible_service.api.model.*;
import org.eclipse.slm.ansible_service.service.app.persistence.AnsibleJobEntity;
import org.eclipse.slm.ansible_service.service.app.persistence.JobEventEntity;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class JobMapper {

    private static final ObjectMapper JSON = new ObjectMapper();

    private JobMapper() {
    }

    public static JobCorrelation correlation(AnsibleJobEntity job) {
        return job.getCorrelationType() == null ? null : new JobCorrelation(job.getCorrelationType(), job.getCorrelationId());
    }

    public static AnsibleJobDTO toDto(AnsibleJobEntity job) {
        Map<String, HostRecap> recap = null;
        if (job.getRecap() != null) {
            recap = new LinkedHashMap<>();
            for (var e : job.getRecap().entrySet()) {
                recap.put(e.getKey(), JSON.convertValue(e.getValue(), HostRecap.class));
            }
        }
        return new AnsibleJobDTO(job.getId(), job.getOwner(), job.getStatus(), job.getErrorCode(), job.getErrorMessage(),
                correlation(job), List.copyOf(job.getResourceIds()), job.getServiceName(), job.getRepo(), job.getRef(), job.getPlaybook(),
                job.getImage(), job.getCreatedAt(), job.getStartedAt(), job.getFinishedAt(), job.getArtifactData(), recap,
                job.getLogsPurgedAt(), job.getLogRetentionDays());
    }

    public static AnsibleJobEventDTO toDto(JobEventEntity event) {
        return new AnsibleJobEventDTO(event.getCounter(), event.getEvent(), event.getHost(), event.getTask(),
                event.isFailed(), event.getStdout(), event.getCreated());
    }

    public static String eventPayload(AnsibleJobEntity job) {
        try {
            return JSON.writeValueAsString(new AnsibleJobEventMessage(job.getId(), job.getStatus(), correlation(job),
                    job.getErrorCode(), job.getErrorMessage(), job.getArtifactData()));
        } catch (Exception e) {
            // no cause: the message could contain artifact data
            throw new IllegalStateException("Cannot serialize job event (" + e.getClass().getSimpleName() + ")");
        }
    }
}
