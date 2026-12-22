package org.eclipse.slm.service_management.features.service_deployment.impl.auditevents;

import org.eclipse.slm.service_management.features.service_deployment.api.provenance.ChangeLogActorType;
import org.eclipse.slm.service_management.features.service_deployment.api.provenance.ChangeLogPolicy;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class DeviceAuditEventChangeLogMapperTest {

    private static DeviceAuditEventEntity event(String actor, String policyId) {
        var entity = new DeviceAuditEventEntity(UUID.randomUUID(), UUID.randomUUID());
        entity.setOccurredAt(Instant.parse("2026-12-15T10:15:30.123456Z"));
        entity.setReceivedAt(Instant.parse("2026-12-15T12:00:00Z"));
        entity.setSubmittedBy("service-account-edge-guard");
        entity.setSource("edge-guard@host-1");
        entity.setActor(actor);
        entity.setAction("LOCAL_ROLLBACK");
        entity.setPolicyId(policyId);
        entity.setPolicyVersion("3");
        entity.setPolicyHash("sha256:abc");
        entity.setFromVersion("1.1.0");
        entity.setToVersion("1.0.0");
        entity.setSummary("Rolled back");
        return entity;
    }

    @Test
    void eventWithoutActorIsRecordedAsDeviceWithThePrincipalAsSubject() {
        var event = event(null, "policy-1");

        var entry = DeviceAuditEventChangeLogMapper.toChangeLogEntry(event, Map.of(), Map.of());

        assertThat(entry.getEntryId())
                .isEqualTo(DeviceAuditEventIds.changeLogEntryId(event.getServiceInstanceId(), event.getEventId()))
                .isNotEqualTo(event.getEventId());
        assertThat(entry.getEntryId().version()).isEqualTo(5);
        assertThat(entry.getOccurredAt()).isEqualTo(Instant.parse("2026-12-15T10:15:30.123Z"));
        assertThat(entry.getAction()).isEqualTo("LOCAL_ROLLBACK");
        assertThat(entry.getActor().getType()).isEqualTo(ChangeLogActorType.DEVICE);
        assertThat(entry.getActor().getSubject()).isEqualTo("service-account-edge-guard");
        assertThat(entry.getActor().getSource()).isEqualTo("edge-guard@host-1");
        assertThat(entry.getPolicy()).isEqualTo(new ChangeLogPolicy("policy-1", "3", "sha256:abc"));
        assertThat(entry.getFromVersion()).isEqualTo("1.1.0");
        assertThat(entry.getToVersion()).isEqualTo("1.0.0");
        assertThat(entry.getSummary()).isEqualTo("Rolled back");
        assertThat(entry.getRequestRef()).isNull();
        assertThat(entry.getOrderId()).isNull();
        assertThat(entry.getChangeRequestId()).isNull();
        assertThat(entry.getJobId()).isNull();
        assertThat(entry.getDetails()).containsOnly(
                Map.entry("submittedBy", "service-account-edge-guard"),
                Map.entry("deviceEventId", event.getEventId().toString()),
                Map.entry("origin", "DEVICE_REPORT"));
    }

    @Test
    void actorNamedByTheDeviceIsOnlyADetail() {
        var event = event("agent:planner-7", "policy-1");

        var entry = DeviceAuditEventChangeLogMapper.toChangeLogEntry(event, Map.of(), Map.of());

        assertThat(entry.getActor().getType()).isEqualTo(ChangeLogActorType.DEVICE);
        assertThat(entry.getActor().getSubject()).isEqualTo("service-account-edge-guard");
        assertThat(entry.getActor().getSource()).isEqualTo("edge-guard@host-1");
        assertThat(entry.getDetails())
                .containsEntry("submittedBy", "service-account-edge-guard")
                .containsEntry("reportedActor", "agent:planner-7");
    }

    @Test
    void detailsAndAdditionalFieldsBecomeStringDetails() {
        var details = new LinkedHashMap<String, Object>();
        details.put("reason", "offline");
        details.put("attempt", 2);
        details.put("dryRun", false);
        details.put("nested", Map.of("a", 1));
        details.put("list", List.of("x", "y"));
        details.put("nothing", null);
        details.put("sequence", "from-details");
        var additional = new LinkedHashMap<String, Object>();
        additional.put("sequence", 42);
        additional.put("host", "host-1");
        additional.put("submittedBy", "spoofed");
        details.put("origin", "spoofed");
        details.put("deviceEventId", "spoofed");
        details.put("reportedActor", "spoofed");

        var entry = DeviceAuditEventChangeLogMapper.toChangeLogEntry(event(null, "p"), details, additional);

        assertThat(entry.getDetails())
                .containsEntry("reason", "offline")
                .containsEntry("attempt", "2")
                .containsEntry("dryRun", "false")
                .containsEntry("nested", "{\"a\":1}")
                .containsEntry("list", "[\"x\",\"y\"]")
                .containsEntry("sequence", "from-details")
                .containsEntry("host", "host-1")
                .containsEntry("submittedBy", "service-account-edge-guard")
                .containsEntry("origin", "DEVICE_REPORT")
                .doesNotContainValue("spoofed")
                .doesNotContainKey("nothing");
    }

    @Test
    void policyVersionAndHashWithoutPolicyIdGoToDetails() {
        var entry = DeviceAuditEventChangeLogMapper.toChangeLogEntry(event(null, null), Map.of(), Map.of());

        assertThat(entry.getPolicy()).isNull();
        assertThat(entry.getDetails())
                .containsEntry("policyVersion", "3")
                .containsEntry("policyHash", "sha256:abc");
    }
}
