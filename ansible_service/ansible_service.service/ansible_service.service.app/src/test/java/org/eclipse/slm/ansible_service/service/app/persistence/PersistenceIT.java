package org.eclipse.slm.ansible_service.service.app.persistence;

import org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.containers.MariaDBContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
@TestPropertySource(locations = "classpath:consul-offline.properties")
@Testcontainers
class PersistenceIT {

    private static final String TENANT_A = "https://kc.example/realms/tenant-a";
    private static final String TENANT_B = "https://kc.example/realms/tenant-b";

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
    @Autowired TestEntityManager em;

    private static AnsibleJobEntity newJob() {
        var job = new AnsibleJobEntity();
        job.setId(UUID.randomUUID());
        job.setOwnerIssuer(TENANT_A);
        job.setOwner("user-1");
        job.setStatus(AnsibleJobStatus.PENDING);
        job.setRepo("https://git.example/r.git");
        job.setRef("main");
        job.setPlaybook("install.yml");
        job.setImage("ee:1");
        job.setCreatedAt(Instant.now());
        return job;
    }

    @Test
    void duplicateEventCounterViolatesUniqueConstraint() {
        var jobId = UUID.randomUUID();
        events.saveAndFlush(new JobEventEntity(jobId, 1, "a", null, null, false, "", Instant.now()));

        assertThatThrownBy(() -> events.saveAndFlush(new JobEventEntity(jobId, 1, "b", null, null, false, "", Instant.now())))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void duplicateLogSequenceViolatesUniqueConstraint() {
        var jobId = UUID.randomUUID();
        logs.saveAndFlush(new JobLogChunkEntity(jobId, 1, "a"));

        assertThatThrownBy(() -> logs.saveAndFlush(new JobLogChunkEntity(jobId, 1, "b")))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void resourcesOfAJobAreStoredInTheJoinTableInOrderAndIndexed() {
        var ids = List.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        var job = newJob();
        job.setResourceIds(ids);
        var without = newJob();
        jobs.saveAndFlush(job);
        jobs.saveAndFlush(without);
        em.clear();

        assertThat(jobs.findById(job.getId()).orElseThrow().getResourceIds()).containsExactlyElementsOf(ids);
        assertThat(jobs.findById(without.getId()).orElseThrow().getResourceIds()).isEmpty();
        var rows = em.getEntityManager().createNativeQuery("select count(*) from ansible_job_resource").getSingleResult();
        assertThat(((Number) rows).intValue()).isEqualTo(3);
        var indexed = em.getEntityManager().createNativeQuery("select count(*) from information_schema.statistics "
                + "where table_schema = database() and table_name = 'ansible_job_resource' "
                + "and index_name = 'idx_job_resource_resource' and column_name = 'resource_id'").getSingleResult();
        assertThat(((Number) indexed).intValue()).isEqualTo(1);
    }

    @Test
    void instantRoundTripKeepsMicroseconds() {
        var job = newJob();
        var created = Instant.parse("2024-05-06T07:08:09.123456Z");
        job.setCreatedAt(created);
        jobs.saveAndFlush(job);
        em.clear();

        assertThat(jobs.findById(job.getId()).orElseThrow().getCreatedAt()).isEqualTo(created);
    }

    @Test
    void nestedArtifactDataRoundTrip() {
        var job = newJob();
        var data = Map.<String, Object>of("vm", Map.of("ips", List.of("10.0.0.1", "10.0.0.2"), "count", 2),
                "flags", List.of(true, Map.of("x", "y")));
        job.setArtifactData(data);
        jobs.saveAndFlush(job);
        em.clear();

        assertThat(jobs.findById(job.getId()).orElseThrow().getArtifactData()).isEqualTo(data);
    }

    @Test
    void findMaxCounterIsZeroForJobWithoutEvents() {
        assertThat(events.findMaxCounter(UUID.randomUUID())).isZero();
    }

    @Test
    void overlongTaskAndErrorMessageAreTruncated() {
        var job = newJob();
        job.setErrorMessage("e".repeat(5000));
        job.setImage("registry.example/" + "i".repeat(400) + ":1");
        jobs.saveAndFlush(job);
        var jobId = job.getId();
        events.saveAndFlush(new JobEventEntity(jobId, 1, "runner_on_ok", "h".repeat(300), "t".repeat(2000), false, "", Instant.now()));
        em.clear();

        assertThat(jobs.findById(jobId).orElseThrow().getErrorMessage()).hasSize(4000);
        var event = events.findByJobIdOrderByCounterAsc(jobId).get(0);
        assertThat(event.getTask()).hasSize(1000);
        assertThat(event.getHost()).hasSize(255);
    }

    @Test
    void storesJobWithArtifactData() {
        var job = newJob();
        job.setArtifactData(Map.of("vm_ip", "10.0.0.42"));
        jobs.saveAndFlush(job);

        var loaded = jobs.findById(job.getId()).orElseThrow();
        assertThat(loaded.getArtifactData()).containsEntry("vm_ip", "10.0.0.42");
        assertThat(jobs.findByStatusIn(java.util.List.of(AnsibleJobStatus.PENDING))).hasSize(1);
        assertThat(jobs.findByOwnerIssuerAndOwnerOrderByCreatedAtDesc(TENANT_A, "user-1")).hasSize(1);
    }

    private AnsibleJobEntity saveJob(String issuer, String owner, Instant createdAt) {
        var job = newJob();
        job.setOwnerIssuer(issuer);
        job.setOwner(owner);
        job.setCreatedAt(createdAt);
        return jobs.saveAndFlush(job);
    }

    @Test
    void jobQueriesAreScopedToIssuer() {
        var t0 = Instant.parse("2024-01-01T00:00:00Z");
        var a1 = saveJob(TENANT_A, "alice", t0);
        var a2 = saveJob(TENANT_A, "alice", t0.plusSeconds(10));
        var aBob = saveJob(TENANT_A, "bob", t0.plusSeconds(5));
        var bAlice = saveJob(TENANT_B, "alice", t0.plusSeconds(20));
        em.clear();

        assertThat(jobs.findByOwnerIssuerAndOwnerOrderByCreatedAtDesc(TENANT_A, "alice"))
                .extracting(AnsibleJobEntity::getId).containsExactly(a2.getId(), a1.getId());
        assertThat(jobs.findByOwnerIssuerAndOwnerOrderByCreatedAtDesc(TENANT_B, "alice"))
                .extracting(AnsibleJobEntity::getId).containsExactly(bAlice.getId());
        assertThat(jobs.findByOwnerIssuerOrderByCreatedAtDesc(TENANT_A))
                .extracting(AnsibleJobEntity::getId).containsExactly(a2.getId(), aBob.getId(), a1.getId());
        assertThat(jobs.findByOwnerIssuerOrderByCreatedAtDesc(TENANT_B))
                .extracting(AnsibleJobEntity::getId).containsExactly(bAlice.getId());
    }

    @Test
    void ownerIssuerIsRequired() {
        var job = newJob();
        job.setOwnerIssuer(null);

        assertThatThrownBy(() -> jobs.saveAndFlush(job)).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void longIssuerIsStored() {
        var issuer = "https://kc.example/realms/" + "\u00e4".repeat(AnsibleJobEntity.OWNER_ISSUER_MAX_LENGTH - 26);
        var owner = "\u00f6".repeat(AnsibleJobEntity.OWNER_MAX_LENGTH);
        var job = saveJob(issuer, owner, Instant.now());
        em.clear();

        var loaded = jobs.findById(job.getId()).orElseThrow();
        assertThat(loaded.getOwnerIssuer()).isEqualTo(issuer).hasSize(AnsibleJobEntity.OWNER_ISSUER_MAX_LENGTH);
        assertThat(loaded.getOwner()).isEqualTo(owner);
    }

    @Test
    void ownerIssuerIndexExists() {
        @SuppressWarnings("unchecked")
        List<String> columns = em.getEntityManager().createNativeQuery(
                "SELECT column_name FROM information_schema.statistics WHERE table_schema = DATABASE() "
                        + "AND table_name = 'ansible_job' AND index_name = 'idx_job_issuer_owner_created' "
                        + "ORDER BY seq_in_index").getResultList();

        assertThat(columns).containsExactly("owner_issuer", "owner", "created_at");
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

    @Test
    void deleteSentBeforeOnlyRemovesEntriesSentBeforeThreshold() {
        var jobId = UUID.randomUUID();
        var now = Instant.now();
        var old = new OutboxEntryEntity(jobId, "{}", now);
        old.setSentAt(now.minus(java.time.Duration.ofDays(8)));
        var recent = new OutboxEntryEntity(jobId, "{}", now);
        recent.setSentAt(now.minus(java.time.Duration.ofDays(1)));
        var unsent = new OutboxEntryEntity(jobId, "{}", now);
        outbox.saveAndFlush(old);
        outbox.saveAndFlush(recent);
        outbox.saveAndFlush(unsent);

        var deleted = outbox.deleteSentBefore(now.minus(java.time.Duration.ofDays(7)));
        em.clear();

        assertThat(deleted).isEqualTo(1);
        assertThat(outbox.findAll()).extracting(OutboxEntryEntity::getId)
                .containsExactlyInAnyOrder(recent.getId(), unsent.getId());
    }

    // --- log retention ---

    private AnsibleJobEntity finishedJob(AnsibleJobStatus status, Instant finishedAt) {
        var job = newJob();
        job.setStatus(status);
        job.setCreatedAt(finishedAt.minusSeconds(60));
        job.setFinishedAt(finishedAt);
        return jobs.saveAndFlush(job);
    }

    private void addLog(UUID jobId, int lines) {
        for (int i = 1; i <= lines; i++) {
            logs.save(new JobLogChunkEntity(jobId, i, "line " + i + "\n"));
            events.save(new JobEventEntity(jobId, i, "runner_on_ok", "h1", "task " + i, false, "out " + i,
                    Instant.now()));
        }
        logs.flush();
        events.flush();
    }

    @Test
    void logRetentionRemovesLogsOfOldFinishedJobsOnlyAndKeepsJobsAndEvents() {
        var now = Instant.parse("2026-06-01T03:45:00Z");
        var old = finishedJob(AnsibleJobStatus.SUCCESSFUL, now.minus(java.time.Duration.ofDays(91)));
        var oldFailed = finishedJob(AnsibleJobStatus.FAILED, now.minus(java.time.Duration.ofDays(200)));
        var recent = finishedJob(AnsibleJobStatus.SUCCESSFUL, now.minus(java.time.Duration.ofDays(89)));
        var withoutLog = finishedJob(AnsibleJobStatus.CANCELED, now.minus(java.time.Duration.ofDays(120)));
        var running = newJob();
        running.setStatus(AnsibleJobStatus.RUNNING);
        // a non-final job never qualifies, even with an old timestamp
        running.setFinishedAt(now.minus(java.time.Duration.ofDays(300)));
        jobs.saveAndFlush(running);
        addLog(old.getId(), 5);
        addLog(oldFailed.getId(), 2);
        addLog(recent.getId(), 3);
        addLog(running.getId(), 1);
        // tiny batches: several job batches and several row batches per job batch
        var retention = new org.eclipse.slm.ansible_service.service.app.jobs.JobLogRetention(jobs, logs, events,
                new org.eclipse.slm.ansible_service.service.app.config.LogRetentionProperties(
                        java.time.Duration.ofDays(90), "-", 1, 2),
                java.time.Clock.fixed(now, java.time.ZoneOffset.UTC));

        var purged = retention.purgeExpiredLogs();
        em.clear();

        assertThat(purged).isEqualTo(2);
        for (var job : List.of(old, oldFailed)) {
            var reloaded = jobs.findById(job.getId()).orElseThrow();
            assertThat(reloaded.getLogsPurgedAt()).isEqualTo(now);
            assertThat(reloaded.getLogRetentionDays()).isEqualTo(90L);
            assertThat(reloaded.getStatus()).isEqualTo(job.getStatus());
            assertThat(reloaded.getFinishedAt()).isEqualTo(job.getFinishedAt());
            assertThat(logs.findByJobIdOrderBySequenceAsc(job.getId())).isEmpty();
            // events stay for the history, only their output (log text) is removed
            assertThat(events.findByJobIdOrderByCounterAsc(job.getId())).isNotEmpty()
                    .allSatisfy(e -> {
                        assertThat(e.getStdout()).isNull();
                        assertThat(e.getTask()).startsWith("task ");
                    });
        }
        assertThat(jobs.findById(recent.getId()).orElseThrow().getLogsPurgedAt()).isNull();
        assertThat(logs.findByJobIdOrderBySequenceAsc(recent.getId())).hasSize(3);
        assertThat(events.findByJobIdOrderByCounterAsc(recent.getId())).allSatisfy(e -> assertThat(e.getStdout()).isNotNull());
        assertThat(jobs.findById(running.getId()).orElseThrow().getLogsPurgedAt()).isNull();
        assertThat(logs.findByJobIdOrderBySequenceAsc(running.getId())).hasSize(1);
        // a job that never had a log is not marked as cleaned up
        assertThat(jobs.findById(withoutLog.getId()).orElseThrow().getLogsPurgedAt()).isNull();

        // a second run finds nothing left
        assertThat(retention.purgeExpiredLogs()).isZero();
    }
}
