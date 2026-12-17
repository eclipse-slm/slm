package org.eclipse.slm.service_management.features.service_deployment.impl.provenance;

import org.eclipse.slm.service_management.features.service_deployment.api.provenance.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=create-drop")
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(ChangeLogServiceImpl.class)
@TestPropertySource(properties = {"service-management.change-log.retention=1s", "service-management.change-log.min-entries-kept=2"})
class ChangeLogServiceImplTest {

    @Autowired ChangeLogServiceImpl service;
    @Autowired ChangeLogEntryRepository repository;
    @Autowired JdbcTemplate jdbc;
    @Autowired jakarta.persistence.EntityManager entityManager;

    private static ChangeLogEntry entry(UUID id, String action) {
        return new ChangeLogEntry(id, Instant.now(), action,
                new ChangeLogActor(ChangeLogActorType.AGENT, "agent-1", "edge"), "req-1", UUID.randomUUID(),
                new ChangeLogModel("model", "1.0", "abc"), "diff/1", List.of(new ChangeLogEvidence("TEST", "PASSED", "r", null)),
                List.of(new ChangeLogApproval(ChangeLogActorType.POLICY, "policy:p@1", Instant.now(), "APPROVED")),
                "job-1", new ChangeLogPolicy("p", "1", "h"), "1.0.0", "1.0.1", "summary",
                Map.of("b", "2", "a", "1"));
    }

    @Test
    void appendReloadVerify() {
        var instance = UUID.randomUUID();
        for (int i = 0; i < 3; i++) service.append(instance, entry(UUID.randomUUID(), "CHANGED"));
        var entries = service.getEntries(instance);
        assertThat(entries).hasSize(3);
        assertThat(entries.get(1).getPreviousHash()).isEqualTo(entries.get(0).getHash());
        assertThat(entries.get(0).getEntry().getDetails()).containsEntry("a", "1");
        assertThat(service.verify(instance)).isTrue();
    }

    @Test
    void duplicateIsIdempotentAndDifferentContentConflicts() {
        var instance = UUID.randomUUID();
        var id = UUID.randomUUID();
        var e = entry(id, "INSTALLED");
        assertThat(service.append(instance, e).getDuplicate()).isFalse();
        assertThat(service.append(instance, e).getDuplicate()).isTrue();
        assertThat(service.getEntries(instance)).hasSize(1);
        assertThatThrownBy(() -> service.append(instance, entry(id, "OTHER")))
                .isInstanceOf(ChangeLogConflictException.class);
    }

    @Test
    void reservedActionsAreRejectedForExternalAppendsButAllowedForTheSlm() {
        var instance = UUID.randomUUID();
        assertThatThrownBy(() -> service.append(instance, entry(UUID.randomUUID(), "UNDEPLOY")))
                .isInstanceOf(ChangeLogReservedActionException.class);
        service.appendBySlm(instance, entry(UUID.randomUUID(), "UNDEPLOY"));
        assertThat(service.getEntries(instance).get(0).getOrigin()).isEqualTo("SLM");
        service.append(instance, entry(UUID.randomUUID(), "LOCAL_CHANGE_APPLIED"));
        assertThat(service.getEntries(instance).get(1).getOrigin()).isEqualTo("EXTERNAL");
    }

    @Test
    void sameEntryIdOfAnotherInstanceDoesNotCollide() {
        var id = UUID.randomUUID();
        service.append(UUID.randomUUID(), entry(id, "X"));
        service.append(UUID.randomUUID(), entry(id, "X"));
    }

    @Test
    void changedReceiveTimeOrSequenceIsDetected() {
        var instance = UUID.randomUUID();
        service.append(instance, entry(UUID.randomUUID(), "A"));
        service.append(instance, entry(UUID.randomUUID(), "B"));
        repository.flush();
        jdbc.update("update change_log_entry set received_at = received_at + interval 1 day where sequence_no = 1");
        entityManager.clear();
        assertThat(service.verify(instance)).isFalse();
    }

    @Test
    void orderIdRoundTripsAndAbsentFieldsAreNotStored() {
        var instance = UUID.randomUUID();
        var order = UUID.randomUUID();
        var base = entry(UUID.randomUUID(), "X");
        service.append(instance, new ChangeLogEntry(base.getEntryId(), base.getOccurredAt(), "X", null, null, null, null,
                null, List.of(), List.of(), null, null, null, null, null, Map.of(), order));
        entityManager.clear();
        assertThat(service.getEntries(instance).get(0).getEntry().getOrderId()).isEqualTo(order);
        assertThat(jdbc.queryForObject("select payload from change_log_entry where entry_id = ?", String.class,
                base.getEntryId().toString())).doesNotContain("null");
    }

    @Test
    void headHashChangesWithEveryAppend() {
        var instance = UUID.randomUUID();
        service.append(instance, entry(UUID.randomUUID(), "A"));
        var head1 = service.getEntries(instance).get(0).getHash();
        service.append(instance, entry(UUID.randomUUID(), "B"));
        assertThat(service.getEntries(instance).get(1).getHash()).isNotEqualTo(head1);
    }

    @Test
    @org.springframework.transaction.annotation.Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    void parallelAppendsKeepASingleVerifiableChain() throws Exception {
        var instance = UUID.randomUUID();
        var pool = java.util.concurrent.Executors.newFixedThreadPool(8);
        try {
            var futures = new java.util.ArrayList<java.util.concurrent.Future<?>>();
            for (int i = 0; i < 24; i++) {
                futures.add(pool.submit(() -> service.append(instance, entry(UUID.randomUUID(), "PARALLEL"))));
            }
            for (var f : futures) f.get(60, java.util.concurrent.TimeUnit.SECONDS);
        } finally {
            pool.shutdown();
        }
        assertThat(service.getEntries(instance)).hasSize(24);
        assertThat(service.getEntries(instance)).extracting(e -> e.getSequence())
                .containsExactlyElementsOf(java.util.stream.LongStream.rangeClosed(1, 24).boxed().toList());
        assertThat(service.verify(instance)).isTrue();
    }

    @Test
    void manipulationIsDetected() {
        var instance = UUID.randomUUID();
        service.append(instance, entry(UUID.randomUUID(), "INSTALLED"));
        service.append(instance, entry(UUID.randomUUID(), "CHANGED"));
        repository.flush();
        assertThat(jdbc.update("update change_log_entry set payload = replace(payload, 'CHANGED', 'HACKED') where payload like '%CHANGED%'"))
                .isEqualTo(1);
        entityManager.clear(); // read the manipulated row, not the cached entity
        assertThat(service.verify(instance)).isFalse();
    }

    @Test
    void manipulatedOriginIsDetected() {
        var instance = UUID.randomUUID();
        service.append(instance, entry(UUID.randomUUID(), "INSTALLED"));
        repository.flush();
        assertThat(jdbc.update("update change_log_entry set origin = 'SLM' where service_instance_id = ?", instance.toString()))
                .isEqualTo(1);
        entityManager.clear();
        assertThat(service.verify(instance)).isFalse();
    }

    @Test
    void pruneKeepsChainVerifiable() throws Exception {
        var instance = UUID.randomUUID();
        for (int i = 0; i < 5; i++) service.append(instance, entry(UUID.randomUUID(), "CHANGED"));
        Thread.sleep(1200);
        assertThat(service.prune(instance)).isEqualTo(3);
        assertThat(service.getEntries(instance)).hasSize(2);
        assertThat(service.verify(instance)).isTrue();
        // the chain continues after the anchor
        service.append(instance, entry(UUID.randomUUID(), "CHANGED"));
        assertThat(service.getEntries(instance)).hasSize(3);
        assertThat(service.verify(instance)).isTrue();
    }
}
