package org.eclipse.slm.ansible_service.service.app.persistence;

import jakarta.persistence.*;

import java.util.UUID;

@Entity
@Table(name = "ansible_job_log_chunk",
        uniqueConstraints = @UniqueConstraint(name = "uq_log_chunk_sequence", columnNames = {"jobId", "sequence"}))
public class JobLogChunkEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private UUID jobId;

    private int sequence;

    @Lob
    @Column(columnDefinition = "LONGTEXT")
    private String content;

    protected JobLogChunkEntity() {
    }

    public JobLogChunkEntity(UUID jobId, int sequence, String content) {
        this.jobId = jobId;
        this.sequence = sequence;
        this.content = content;
    }

    public UUID getJobId() { return jobId; }
    public int getSequence() { return sequence; }
    public String getContent() { return content; }
}
