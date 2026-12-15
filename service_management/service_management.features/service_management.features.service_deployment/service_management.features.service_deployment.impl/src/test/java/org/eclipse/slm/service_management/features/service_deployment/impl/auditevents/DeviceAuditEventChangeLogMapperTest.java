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

    private static ValidatedDeviceAuditEvent event(String actor, String policyId, Map<String, Object> details,
                                                   Map<String, Object> additionalFields) {
        return new ValidatedDeviceAuditEvent(UUID.randomUUID(), Instant.parse("2026-12-15T10:15:30Z"),
                "edge-guard@host-1", actor, "LOCAL_ROLLBACK", policyId, "3", "sha256:abc", "1.1.0", "1.0.0",
                "Rolled back", details, additionalFields);
    }

    @Test
    void eventWithoutActorIsRecordedAsDeviceWithThePrincipalAsSubject() {
        var event = event(null, "policy-1", Map.of(), Map.of());

        var entry = DeviceAuditEventChangeLogMapper.toChangeLogEntry(event, "service-account-edge-guard");

        assertThat(entry.getEntryId()).isEqualTo(event.eventId());
        assertThat(entry.getOccurredAt()).isEqualTo(event.occurredAt());
        assertThat(entry.getAction()).isEqualTo("LOCAL_ROLLBACK");
        assertThat(entry.getActor().getType()).isEqualTo(ChangeLogActorType.DEVICE);
        assertThat(entry.getActor().getSubject()).isEqualTo("service-account-edge-guard");
        assertThat(entry.getActor().getSource()).isEqualTo("edge-guard@host-1");
        assertThat(entry.getPolicy()).isEqualTo(new ChangeLogPolicy("policy-1", "3", "sha256:abc"));
        assertThat(entry.getFromVersion()).isEqualTo("1.1.0");
        assertThat(entry.getToVersion()).isEqualTo("1.0.0");
        assertThat(entry.getSummary()).isEqualTo("Rolled back");
        assertThat(entry.getDetails()).containsExactly(Map.entry("submittedBy", "service-account-edge-guard"));
    }

    @Test
    void eventWithActorIsRecordedAsAgent() {
        var event = event("agent:planner-7", "policy-1", Map.of(), Map.of());

        var entry = DeviceAuditEventChangeLogMapper.toChangeLogEntry(event, "service-account-edge-guard");

        assertThat(entry.getActor().getType()).isEqualTo(ChangeLogActorType.AGENT);
        assertThat(entry.getActor().getSubject()).isEqualTo("agent:planner-7");
        assertThat(entry.getActor().getSource()).isEqualTo("edge-guard@host-1");
        assertThat(entry.getDetails()).containsEntry("submittedBy", "service-account-edge-guard");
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

        var entry = DeviceAuditEventChangeLogMapper.toChangeLogEntry(event(null, "p", details, additional), "sa");

        assertThat(entry.getDetails())
                .containsEntry("reason", "offline")
                .containsEntry("attempt", "2")
                .containsEntry("dryRun", "false")
                .containsEntry("nested", "{\"a\":1}")
                .containsEntry("list", "[\"x\",\"y\"]")
                .containsEntry("sequence", "from-details")
                .containsEntry("host", "host-1")
                .containsEntry("submittedBy", "sa")
                .doesNotContainKey("nothing");
    }

    @Test
    void policyVersionAndHashWithoutPolicyIdGoToDetails() {
        var entry = DeviceAuditEventChangeLogMapper.toChangeLogEntry(event(null, null, Map.of(), Map.of()), "sa");

        assertThat(entry.getPolicy()).isNull();
        assertThat(entry.getDetails())
                .containsEntry("policyVersion", "3")
                .containsEntry("policyHash", "sha256:abc");
    }
}
