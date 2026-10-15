package org.eclipse.slm.ansible_service.service.app.persistence;

import org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MariaDBContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
@Testcontainers
class PersistenceIT {

    @Container
    static MariaDBContainer<?> db = new MariaDBContainer<>("mariadb:11.4");

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", db::getJdbcUrl);
        r.add("spring.datasource.username", db::getUsername);
        r.add("spring.datasource.password", db::getPassword);
    }

    @Autowired AnsibleJobRepository jobs;
    @Autowired JobEventRepository events;
    @Autowired JobLogChunkRepository logs;
    @Autowired OutboxEntryRepository outbox;

    @Test
    void storesJobWithArtifactData() {
        var job = new AnsibleJobEntity();
        job.setId(UUID.randomUUID());
        job.setOwner("user-1");
        job.setStatus(AnsibleJobStatus.PENDING);
        job.setRepo("https://git.example/r.git");
        job.setRef("main");
        job.setPlaybook("install.yml");
        job.setImage("ee:1");
        job.setCreatedAt(Instant.now());
        job.setArtifactData(Map.of("vm_ip", "10.0.0.42"));
        jobs.saveAndFlush(job);

        var loaded = jobs.findById(job.getId()).orElseThrow();
        assertThat(loaded.getArtifactData()).containsEntry("vm_ip", "10.0.0.42");
        assertThat(jobs.findByStatusIn(java.util.List.of(AnsibleJobStatus.PENDING))).hasSize(1);
        assertThat(jobs.findByOwnerOrderByCreatedAtDesc("user-1")).hasSize(1);
    }

    @Test
    void storesEventsLogsAndOutboxInOrder() {
        var jobId = UUID.randomUUID();
        events.save(new JobEventEntity(jobId, 2, "runner_on_ok", "h1", "t2", false, "ok", Instant.now()));
        events.save(new JobEventEntity(jobId, 1, "playbook_on_start", null, null, false, "", Instant.now()));
        logs.save(new JobLogChunkEntity(jobId, 1, "line a\n"));
        logs.save(new JobLogChunkEntity(jobId, 2, "line b\n"));
        outbox.save(new OutboxEntryEntity(jobId, "{\"status\":\"RUNNING\"}", Instant.now()));

        assertThat(events.findByJobIdOrderByCounterAsc(jobId)).extracting(JobEventEntity::getCounter).containsExactly(1, 2);
        assertThat(logs.findByJobIdOrderBySequenceAsc(jobId)).extracting(JobLogChunkEntity::getContent)
                .containsExactly("line a\n", "line b\n");
        assertThat(outbox.findTop100BySentAtIsNullOrderByIdAsc()).hasSize(1);
        assertThat(events.findMaxCounter(jobId)).isEqualTo(2);
    }
}
