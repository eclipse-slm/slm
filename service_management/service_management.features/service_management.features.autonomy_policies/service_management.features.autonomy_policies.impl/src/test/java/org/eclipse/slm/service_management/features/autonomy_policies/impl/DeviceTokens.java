package org.eclipse.slm.service_management.features.autonomy_policies.impl;

import org.eclipse.slm.service_management.features.change_requests.api.DeviceIdentity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/** Tokens of devices, persons and API keys for the access tests. */
final class DeviceTokens {

    private DeviceTokens() {
    }

    /** Token of the instance's own client {@code slm-service-<instanceId>} with the role slm-device. */
    static Authentication device(UUID serviceInstanceId, String... extraRoles) {
        var roles = new java.util.ArrayList<>(List.of("slm-device"));
        roles.addAll(Arrays.asList(extraRoles));
        return jwt(DeviceIdentity.clientId(serviceInstanceId), roles.toArray(String[]::new));
    }

    static Authentication user(String... roles) {
        return jwt("ui", roles);
    }

    static Authentication apiKey() {
        return new UsernamePasswordAuthenticationToken("api-key", null, List.of(new SimpleGrantedAuthority("API_KEY")));
    }

    static Authentication jwt(String azp, String... roles) {
        var jwt = Jwt.withTokenValue("token").header("alg", "none").subject(UUID.randomUUID().toString())
                .claim("azp", azp).build();
        return new JwtAuthenticationToken(jwt,
                Arrays.stream(roles).map(role -> new SimpleGrantedAuthority("ROLE_" + role)).toList());
    }
}
