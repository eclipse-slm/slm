package org.eclipse.slm.ansible_service.service.app.persistence;

import jakarta.persistence.*;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobErrorCode;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus;

import org.hibernate.annotations.BatchSize;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Entity
@Table(name = "ansible_job", indexes = {
        @Index(name = "idx_job_issuer_owner_created", columnList = "ownerIssuer, owner, createdAt"),
        @Index(name = "idx_job_status", columnList = "status"),
        @Index(name = "idx_job_finished", columnList = "finishedAt")
})
public class AnsibleJobEntity {

    /**
     * Max length of {@link #getOwnerIssuer()}. Together with {@link #OWNER_MAX_LENGTH} it keeps the index
     * (ownerIssuer, owner, createdAt) below InnoDB's 3072 byte key limit with utf8mb4 (512*4 + 200*4 + 8 bytes).
     */
    public static final int OWNER_ISSUER_MAX_LENGTH = 512;
    /** Max length of {@link #getOwner()} (token subject; Keycloak subjects are 36 char UUIDs). */
    public static final int OWNER_MAX_LENGTH = 200;

    @Id
    private UUID id;

    /** Issuer (Keycloak realm URL, without trailing "/") of the owner; jobs are only visible within it. */
    @Column(nullable = false, length = OWNER_ISSUER_MAX_LENGTH)
    private String ownerIssuer;

    @Column(nullable = false, length = OWNER_MAX_LENGTH)
    private String owner;

    private boolean systemJob;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private AnsibleJobStatus status;

    @Enumerated(EnumType.STRING)
    private AnsibleJobErrorCode errorCode;

    @Column(length = Columns.ERROR_MESSAGE_LENGTH)
    private String errorMessage;

    private String correlationType;
    private String correlationId;

    /** Resources the job targets in request order, stored in the join table {@code ansible_job_resource}. */
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "ansible_job_resource",
            joinColumns = @JoinColumn(name = "job_id"),
            indexes = @Index(name = "idx_job_resource_resource", columnList = "resource_id"))
    @Column(name = "resource_id", nullable = false)
    @OrderColumn(name = "position")
    @BatchSize(size = 100)
    private List<UUID> resourceIds = new ArrayList<>();
    private String serviceName;

    @Column(nullable = false, length = 1000)
    private String repo;
    @Column(nullable = false)
    private String ref;
    private String commitId;
    @Column(nullable = false)
    private String playbook;
    @Column(nullable = false, length = Columns.IMAGE_LENGTH)
    private String image;

    /** JSON of the original AnsibleJobCreateRequest without secretVars. */
    @Lob
    @Column(columnDefinition = "LONGTEXT")
    private String requestJson;

    private String containerId;

    @Column(nullable = false)
    private Instant createdAt;
    private Instant startedAt;
    private Instant finishedAt;

    /**
     * When the log retention cleanup removed the log of this job (log chunks and the output of its events); null
     * while the log is available. The job itself, its status, timestamps and events are kept.
     */
    private Instant logsPurgedAt;

    /** Log retention (max-age in whole days) that applied when the log was removed; null if not removed. */
    private Long logRetentionDays;

    @Lob
    @Column(columnDefinition = "LONGTEXT")
    @Convert(converter = JsonMapConverter.class)
    private Map<String, Object> artifactData;

    @Lob
    @Column(columnDefinition = "LONGTEXT")
    @Convert(converter = JsonMapConverter.class)
    private Map<String, Object> recap;

    public UUID getId() { return id; }
    public void setId(UUID id) { this.id = id; }
    public String getOwnerIssuer() { return ownerIssuer; }
    public void setOwnerIssuer(String ownerIssuer) { this.ownerIssuer = ownerIssuer; }
    public String getOwner() { return owner; }
    public void setOwner(String owner) { this.owner = owner; }
    public boolean isSystemJob() { return systemJob; }
    public void setSystemJob(boolean systemJob) { this.systemJob = systemJob; }
    public AnsibleJobStatus getStatus() { return status; }
    public void setStatus(AnsibleJobStatus status) { this.status = status; }
    public AnsibleJobErrorCode getErrorCode() { return errorCode; }
    public void setErrorCode(AnsibleJobErrorCode errorCode) { this.errorCode = errorCode; }
    public String getErrorMessage() { return errorMessage; }
    /** Truncated to the column length ({@value Columns#ERROR_MESSAGE_LENGTH}) so updates never fail. */
    public void setErrorMessage(String errorMessage) {
        this.errorMessage = Columns.truncate(errorMessage, Columns.ERROR_MESSAGE_LENGTH);
    }
    public String getCorrelationType() { return correlationType; }
    public void setCorrelationType(String correlationType) { this.correlationType = correlationType; }
    public String getCorrelationId() { return correlationId; }
    public void setCorrelationId(String correlationId) { this.correlationId = correlationId; }
    public List<UUID> getResourceIds() { return resourceIds; }
    public void setResourceIds(List<UUID> resourceIds) {
        this.resourceIds = resourceIds == null ? new ArrayList<>() : new ArrayList<>(resourceIds);
    }
    public String getServiceName() { return serviceName; }
    public void setServiceName(String serviceName) { this.serviceName = serviceName; }
    public String getRepo() { return repo; }
    public void setRepo(String repo) { this.repo = repo; }
    public String getRef() { return ref; }
    public void setRef(String ref) { this.ref = ref; }
    public String getCommitId() { return commitId; }
    public void setCommitId(String commitId) { this.commitId = commitId; }
    public String getPlaybook() { return playbook; }
    public void setPlaybook(String playbook) { this.playbook = playbook; }
    public String getImage() { return image; }
    public void setImage(String image) { this.image = image; }
    public String getRequestJson() { return requestJson; }
    public void setRequestJson(String requestJson) { this.requestJson = requestJson; }
    public String getContainerId() { return containerId; }
    public void setContainerId(String containerId) { this.containerId = containerId; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getStartedAt() { return startedAt; }
    public void setStartedAt(Instant startedAt) { this.startedAt = startedAt; }
    public Instant getFinishedAt() { return finishedAt; }
    public void setFinishedAt(Instant finishedAt) { this.finishedAt = finishedAt; }
    public Instant getLogsPurgedAt() { return logsPurgedAt; }
    public void setLogsPurgedAt(Instant logsPurgedAt) { this.logsPurgedAt = logsPurgedAt; }
    public Long getLogRetentionDays() { return logRetentionDays; }
    public void setLogRetentionDays(Long logRetentionDays) { this.logRetentionDays = logRetentionDays; }
    public Map<String, Object> getArtifactData() { return artifactData; }
    public void setArtifactData(Map<String, Object> artifactData) { this.artifactData = artifactData; }
    public Map<String, Object> getRecap() { return recap; }
    public void setRecap(Map<String, Object> recap) { this.recap = recap; }
}
