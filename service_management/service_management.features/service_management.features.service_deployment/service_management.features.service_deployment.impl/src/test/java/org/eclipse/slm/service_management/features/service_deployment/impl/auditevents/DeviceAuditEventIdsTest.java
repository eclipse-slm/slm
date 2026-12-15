package org.eclipse.slm.service_management.features.service_deployment.impl.auditevents;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class DeviceAuditEventIdsTest {

    @Test
    void uuidV5MatchesTheRfcExample() {
        // RFC 9562, Appendix A.4: DNS namespace, name "www.example.com"
        var dns = UUID.fromString("6ba7b810-9dad-11d1-80b4-00c04fd430c8");

        assertThat(DeviceAuditEventIds.uuidV5(dns, "www.example.com"))
                .isEqualTo(UUID.fromString("2ed6657d-e927-568b-95e1-2665a8aea6a2"));
    }

    @Test
    void entryIdDependsOnInstanceAndEventId() {
        var eventId = UUID.randomUUID();
        var a = UUID.randomUUID();

        assertThat(DeviceAuditEventIds.changeLogEntryId(a, eventId)).isEqualTo(DeviceAuditEventIds.changeLogEntryId(a, eventId));
        assertThat(DeviceAuditEventIds.changeLogEntryId(a, eventId))
                .isNotEqualTo(DeviceAuditEventIds.changeLogEntryId(UUID.randomUUID(), eventId));
    }
}
