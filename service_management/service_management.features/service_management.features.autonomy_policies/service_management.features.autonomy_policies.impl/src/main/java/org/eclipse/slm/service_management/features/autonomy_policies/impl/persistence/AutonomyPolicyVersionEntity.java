package org.eclipse.slm.service_management.features.autonomy_policies.impl.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import jakarta.persistence.Version;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicyStatus;

import java.time.Instant;
import java.util.UUID;

/**
 * One version of an autonomy policy. The spec is stored as canonical JSON; once a version is approved, spec and hash
 * are never changed again (only the status moves on to SUPERSEDED or REVOKED).
 */
@Entity
@Table(name = "autonomy_policy_version",
        uniqueConstraints = @UniqueConstraint(columnNames = {"policy_id", "version"}))
public class AutonomyPolicyVersionEntity {

    @Id
    @Column(name = "id", length = 36, nullable = false)
    private UUID id = UUID.randomUUID();

    @Version
    @Column(name = "entity_version")
    private Long entityVersion;

    @Column(name = "policy_id", length = 36, nullable = false)
    private UUID policyId;

    @Column(name = "version", nullable = false)
    private int version;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private AutonomyPolicyStatus status = AutonomyPolicyStatus.DRAFT;

    @Column(name = "spec_json", columnDefinition = "LONGTEXT", nullable = false)
    private String specJson;

    @Column(name = "content_hash", length = 64, nullable = false)
    private String contentHash;

    @Column(name = "created_by")
    private String createdBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "approved_by")
    private String approvedBy;

    @Column(name = "approved_at")
    private Instant approvedAt;

    protected AutonomyPolicyVersionEntity() {
    }

    public AutonomyPolicyVersionEntity(UUID policyId, int version, String specJson, String contentHash, String createdBy) {
        this.policyId = policyId;
        this.version = version;
        this.specJson = specJson;
        this.contentHash = contentHash;
        this.createdBy = createdBy;
    }

    public UUID getId() { return id; }
    public UUID getPolicyId() { return policyId; }
    public int getVersion() { return version; }
    public AutonomyPolicyStatus getStatus() { return status; }
    public void setStatus(AutonomyPolicyStatus status) { this.status = status; }
    public String getSpecJson() { return specJson; }
    public String getContentHash() { return contentHash; }
    public String getCreatedBy() { return createdBy; }
    public Instant getCreatedAt() { return createdAt; }
    public String getApprovedBy() { return approvedBy; }
    public Instant getApprovedAt() { return approvedAt; }

    /** Replaces the spec of a draft. */
    public void updateDraft(String specJson, String contentHash) {
        if (status != AutonomyPolicyStatus.DRAFT) {
            throw new IllegalStateException("Only a draft can be changed");
        }
        this.specJson = specJson;
        this.contentHash = contentHash;
    }

    public void approve(String approvedBy, Instant approvedAt) {
        this.status = AutonomyPolicyStatus.APPROVED;
        this.approvedBy = approvedBy;
        this.approvedAt = approvedAt;
    }
}
