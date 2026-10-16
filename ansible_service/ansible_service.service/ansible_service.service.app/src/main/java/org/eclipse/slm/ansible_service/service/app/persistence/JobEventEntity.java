package org.eclipse.slm.ansible_service.service.app.persistence;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "ansible_job_event",
        uniqueConstraints = @UniqueConstraint(name = "uq_job_event_counter", columnNames = {"jobId", "counter"}))
public class JobEventEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private UUID jobId;

    private int counter;
    private String event;
    private String host;
    @Column(length = Columns.TASK_LENGTH)
    private String task;
    private boolean failed;
    @Lob
    @Column(columnDefinition = "LONGTEXT")
    private String stdout;
    private Instant created;

    protected JobEventEntity() {
    }

    /** event, host (255) and task ({@value Columns#TASK_LENGTH}) are truncated to their column lengths. */
    public JobEventEntity(UUID jobId, int counter, String event, String host, String task, boolean failed,
                          String stdout, Instant created) {
        this.jobId = jobId;
        this.counter = counter;
        this.event = Columns.truncate(event, Columns.DEFAULT_LENGTH);
        this.host = Columns.truncate(host, Columns.DEFAULT_LENGTH);
        this.task = Columns.truncate(task, Columns.TASK_LENGTH);
        this.failed = failed;
        this.stdout = stdout;
        this.created = created;
    }

    public UUID getJobId() { return jobId; }
    public int getCounter() { return counter; }
    public String getEvent() { return event; }
    public String getHost() { return host; }
    public String getTask() { return task; }
    public boolean isFailed() { return failed; }
    public String getStdout() { return stdout; }
    public Instant getCreated() { return created; }
}
