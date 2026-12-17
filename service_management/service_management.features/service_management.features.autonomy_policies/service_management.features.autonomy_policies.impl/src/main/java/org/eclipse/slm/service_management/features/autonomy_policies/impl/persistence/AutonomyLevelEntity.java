package org.eclipse.slm.service_management.features.autonomy_policies.impl.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyLevel;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "autonomy_level")
public class AutonomyLevelEntity {

    @Id
    @Column(name = "policy_id", length = 36, nullable = false)
    private UUID policyId;

    @Version
    @Column(name = "entity_version")
    private Long entityVersion;

    @Enumerated(EnumType.STRING)
    @Column(name = "level", nullable = false, length = 32)
    private AutonomyLevel level = AutonomyLevel.PROPOSE_ONLY;

    @Column(name = "changed_by")
    private String changedBy;

    @Column(name = "changed_at", nullable = false)
    private Instant changedAt = Instant.now();

    @Column(name = "reason", length = 1024)
    private String reason;

    protected AutonomyLevelEntity() {
    }

    public AutonomyLevelEntity(UUID policyId) {
        this.policyId = policyId;
    }

    public UUID getPolicyId() { return policyId; }
    public AutonomyLevel getLevel() { return level; }
    public String getChangedBy() { return changedBy; }
    public Instant getChangedAt() { return changedAt; }
    public String getReason() { return reason; }

    public void change(AutonomyLevel level, String changedBy, Instant changedAt, String reason) {
        this.level = level;
        this.changedBy = changedBy;
        this.changedAt = changedAt;
        this.reason = reason;
    }
}
