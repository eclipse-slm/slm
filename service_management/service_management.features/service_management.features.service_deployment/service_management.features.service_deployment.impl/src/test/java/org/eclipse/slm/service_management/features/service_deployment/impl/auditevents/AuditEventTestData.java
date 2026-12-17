package org.eclipse.slm.service_management.features.service_deployment.impl.auditevents;

import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEvent;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;

final class AuditEventTestData {

    /** Within the accepted occurredAt window (default max age 30 days) whenever the tests run. */
    static final Instant OCCURRED_AT = Instant.now().truncatedTo(ChronoUnit.SECONDS).minus(Duration.ofHours(2));

    private AuditEventTestData() {
    }

    static DeviceAuditEvent event(UUID eventId) {
        var event = new DeviceAuditEvent();
        event.setEventId(eventId.toString());
        event.setOccurredAt(OCCURRED_AT.toString());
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

    /** Authority of the realm role a caller needs to report events. */
    static final String DEVICE_AUTHORITY = "ROLE_slm-device";

    /** Token of a service account (client credentials) with the role slm-device that is member of the given groups. */
    static JwtAuthenticationToken serviceAccountToken(String clientId, List<String> groups) {
        var jwt = Jwt.withTokenValue("token")
                .header("alg", "none")
                .subject(UUID.randomUUID().toString())
                .claim("preferred_username", "service-account-" + clientId)
                .claim("azp", clientId)
                .claim("groups", groups)
                .build();
        return new JwtAuthenticationToken(jwt, List.of(new SimpleGrantedAuthority("ROLE_default-roles-fabos"),
                new SimpleGrantedAuthority(DEVICE_AUTHORITY)), "service-account-" + clientId);
    }

    /** Token of a service account with the role slm-device and a fixed subject. */
    static JwtAuthenticationToken serviceAccountToken(String clientId, String subject, List<String> groups) {
        var jwt = Jwt.withTokenValue("token")
                .header("alg", "none")
                .subject(subject)
                .claim("preferred_username", "service-account-" + clientId)
                .claim("azp", clientId)
                .claim("groups", groups)
                .build();
        return new JwtAuthenticationToken(jwt, List.of(new SimpleGrantedAuthority(DEVICE_AUTHORITY)),
                "service-account-" + clientId);
    }

    /** Token of a user (e.g. a member of the owner group) without the role slm-device. */
    static JwtAuthenticationToken userTokenWithoutDeviceRole(List<String> groups) {
        var jwt = Jwt.withTokenValue("token")
                .header("alg", "none")
                .subject(UUID.randomUUID().toString())
                .claim("preferred_username", "jane.doe")
                .claim("groups", groups)
                .build();
        return new JwtAuthenticationToken(jwt, List.of(new SimpleGrantedAuthority("ROLE_slm-user")), "jane.doe");
    }
}
