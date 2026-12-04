package org.eclipse.slm.ansible_service.service.app.persistence;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "ansible_outbox", indexes = @Index(name = "idx_outbox_sent", columnList = "sentAt"))
public class OutboxEntryEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private UUID jobId;

    @Lob
    @Column(columnDefinition = "LONGTEXT", nullable = false)
    private String payload;

    @Column(nullable = false)
    private Instant createdAt;

    private Instant sentAt;

    protected OutboxEntryEntity() {
    }

    public OutboxEntryEntity(UUID jobId, String payload, Instant createdAt) {
        this.jobId = jobId;
        this.payload = payload;
        this.createdAt = createdAt;
    }

    public Long getId() { return id; }
    public UUID getJobId() { return jobId; }
    public String getPayload() { return payload; }
    public Instant getSentAt() { return sentAt; }
    public void setSentAt(Instant sentAt) { this.sentAt = sentAt; }
}
