package org.eclipse.slm.service_management.features.change_requests.api;

import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.Arrays;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class DeviceIdentityTest {

    private final UUID instance = UUID.randomUUID();

    static JwtAuthenticationToken token(String azp, String... roles) {
        var jwt = Jwt.withTokenValue("token").header("alg", "none").subject("service-account").claim("azp", azp).build();
        return new JwtAuthenticationToken(jwt, Arrays.stream(roles).map(r -> new SimpleGrantedAuthority("ROLE_" + r)).toList());
    }

    @Test
    void clientIdOfAnInstance() {
        assertThat(DeviceIdentity.clientId(instance)).isEqualTo("slm-service-" + instance);
    }

    @Test
    void deviceTokenOfTheInstanceClientIsBoundToTheInstance() {
        var token = token(DeviceIdentity.clientId(instance), "slm-device");

        assertThat(DeviceIdentity.isDevice(token)).isTrue();
        assertThat(DeviceIdentity.boundServiceInstanceId(token)).contains(instance);
        assertThat(DeviceIdentity.isBoundTo(token, instance)).isTrue();
        assertThat(DeviceIdentity.isBoundTo(token, UUID.randomUUID())).isFalse();
        assertThat(DeviceIdentity.isBoundTo(token, null)).isFalse();
    }

    @Test
    void instanceClientWithoutDeviceRoleIsNotBound() {
        var token = token(DeviceIdentity.clientId(instance));

        assertThat(DeviceIdentity.isDevice(token)).isFalse();
        assertThat(DeviceIdentity.boundServiceInstanceId(token)).isEmpty();
        assertThat(DeviceIdentity.isIssuedToInstanceClient(token, instance)).isTrue();
    }

    @Test
    void deviceOfAnotherClientIsNotBound() {
        assertThat(DeviceIdentity.boundServiceInstanceId(token("edge-guard", "slm-device"))).isEmpty();
        assertThat(DeviceIdentity.boundServiceInstanceId(token("slm-service-not-a-uuid", "slm-device"))).isEmpty();
        assertThat(DeviceIdentity.boundServiceInstanceId(token(null, "slm-device"))).isEmpty();
        // non-canonical spelling of the id is not the issued client id
        assertThat(DeviceIdentity.boundServiceInstanceId(
                token("slm-service-" + instance.toString().toUpperCase(), "slm-device"))).isEmpty();
    }

    @Test
    void nonJwtCallersAreNeverBound() {
        var apiKey = new UsernamePasswordAuthenticationToken("key", null,
                java.util.List.of(new SimpleGrantedAuthority("ROLE_slm-device")));

        assertThat(DeviceIdentity.isDevice(apiKey)).isTrue();
        assertThat(DeviceIdentity.boundServiceInstanceId(apiKey)).isEmpty();
        assertThat(DeviceIdentity.isDevice(null)).isFalse();
        assertThat(DeviceIdentity.boundServiceInstanceId(null)).isEmpty();
    }
}
