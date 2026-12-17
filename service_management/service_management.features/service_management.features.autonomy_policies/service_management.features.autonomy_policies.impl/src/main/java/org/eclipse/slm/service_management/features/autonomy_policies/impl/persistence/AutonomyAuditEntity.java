package org.eclipse.slm.service_management.features.autonomy_policies.impl.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyAuditAction;

import java.time.Instant;
import java.util.UUID;

/** Append-only audit entry; there is no update or delete path. */
@Entity
@Table(name = "autonomy_audit", indexes = {
        @Index(name = "idx_autonomy_audit_policy", columnList = "policy_id"),
        @Index(name = "idx_autonomy_audit_change_request", columnList = "change_request_id")
})
public class AutonomyAuditEntity {

    @Id
    @Column(name = "id", length = 36, nullable = false)
    private UUID id = UUID.randomUUID();

    @Column(name = "policy_id", length = 36, nullable = false)
    private UUID policyId;

    @Column(name = "policy_version")
    private Integer policyVersion;

    @Column(name = "timestamp", nullable = false)
    private Instant timestamp;

    @Column(name = "actor")
    private String actor;

    @Enumerated(EnumType.STRING)
    @Column(name = "action", nullable = false, length = 32)
    private AutonomyAuditAction action;

    @Column(name = "change_request_id", length = 36)
    private UUID changeRequestId;

    @Column(name = "details", columnDefinition = "TEXT")
    private String details;

    protected AutonomyAuditEntity() {
    }

    public AutonomyAuditEntity(UUID policyId, Integer policyVersion, Instant timestamp, String actor,
                               AutonomyAuditAction action, UUID changeRequestId, String details) {
        this.policyId = policyId;
        this.policyVersion = policyVersion;
        this.timestamp = timestamp;
        this.actor = actor;
        this.action = action;
        this.changeRequestId = changeRequestId;
        this.details = details;
    }

    public UUID getId() { return id; }
    public UUID getPolicyId() { return policyId; }
    public Integer getPolicyVersion() { return policyVersion; }
    public Instant getTimestamp() { return timestamp; }
    public String getActor() { return actor; }
    public AutonomyAuditAction getAction() { return action; }
    public UUID getChangeRequestId() { return changeRequestId; }
    public String getDetails() { return details; }
}
