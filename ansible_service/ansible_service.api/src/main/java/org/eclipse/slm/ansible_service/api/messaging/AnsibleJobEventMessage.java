package org.eclipse.slm.ansible_service.api.messaging;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobErrorCode;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus;
import org.eclipse.slm.ansible_service.api.model.JobCorrelation;
import org.eclipse.slm.common.messaging.AbstractEventMessage;

import java.util.Map;
import java.util.UUID;

@JsonIgnoreProperties(ignoreUnknown = true)
public class AnsibleJobEventMessage extends AbstractEventMessage<AnsibleJobEventType> {

    public static final String EXCHANGE_NAME = "ansible";
    public static final String ROUTING_KEY_PREFIX = "ansible-job";

    private final UUID jobId;
    private final AnsibleJobStatus status;
    private final JobCorrelation correlation;
    private final AnsibleJobErrorCode errorCode;
    private final String errorMessage;
    private final Map<String, Object> artifactData;

    @JsonCreator
    public AnsibleJobEventMessage(@JsonProperty("jobId") UUID jobId,
                                  @JsonProperty("status") AnsibleJobStatus status,
                                  @JsonProperty("correlation") JobCorrelation correlation,
                                  @JsonProperty("errorCode") AnsibleJobErrorCode errorCode,
                                  @JsonProperty("errorMessage") String errorMessage,
                                  @JsonProperty("artifactData") Map<String, Object> artifactData) {
        super(EXCHANGE_NAME, ROUTING_KEY_PREFIX, AnsibleJobEventType.CHANGED);
        this.jobId = jobId;
        this.status = status;
        this.correlation = correlation;
        this.errorCode = errorCode;
        this.errorMessage = errorMessage;
        this.artifactData = artifactData;
    }

    @JsonProperty("jobId")
    public UUID getJobId() { return jobId; }

    @JsonProperty("status")
    public AnsibleJobStatus getStatus() { return status; }

    @JsonProperty("correlation")
    public JobCorrelation getCorrelation() { return correlation; }

    @JsonProperty("errorCode")
    public AnsibleJobErrorCode getErrorCode() { return errorCode; }

    @JsonProperty("errorMessage")
    public String getErrorMessage() { return errorMessage; }

    @JsonProperty("artifactData")
    public Map<String, Object> getArtifactData() { return artifactData; }
}
