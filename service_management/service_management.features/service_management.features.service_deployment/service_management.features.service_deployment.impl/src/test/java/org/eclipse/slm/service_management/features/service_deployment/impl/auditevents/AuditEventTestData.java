package org.eclipse.slm.service_management.features.service_deployment.impl.auditevents;

import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEvent;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.List;
import java.util.Map;
import java.util.UUID;

final class AuditEventTestData {

    private AuditEventTestData() {
    }

    static DeviceAuditEvent event(UUID eventId) {
        var event = new DeviceAuditEvent();
        event.setEventId(eventId.toString());
        event.setOccurredAt("2026-12-15T10:15:30Z");
        event.setSource("edge-guard@host-1");
        event.setAction("LOCAL_CHANGE_APPLIED");
        event.setPolicyId("policy-1");
        event.setPolicyVersion("3");
        event.setPolicyHash("sha256:abc");
        event.setFromVersion("1.0.0");
        event.setToVersion("1.1.0");
        event.setSummary("Applied a local change within the policy");
        event.setDetails(Map.of("reason", "offline", "attempt", 2));
        return event;
    }

    /** Token of a service account (client credentials) that is member of the given groups. */
    static JwtAuthenticationToken serviceAccountToken(String clientId, List<String> groups) {
        var jwt = Jwt.withTokenValue("token")
                .header("alg", "none")
                .subject(UUID.randomUUID().toString())
                .claim("preferred_username", "service-account-" + clientId)
                .claim("azp", clientId)
                .claim("groups", groups)
                .build();
        return new JwtAuthenticationToken(jwt, List.of(new SimpleGrantedAuthority("ROLE_default-roles-fabos")),
                "service-account-" + clientId);
    }
}
