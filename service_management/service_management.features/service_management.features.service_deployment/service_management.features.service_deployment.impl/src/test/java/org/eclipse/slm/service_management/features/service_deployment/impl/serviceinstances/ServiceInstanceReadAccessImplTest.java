package org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances;

import org.eclipse.slm.common.access.AccessMode;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstance;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ServiceInstanceReadAccessImplTest {

    private final ServiceInstancePersistence persistence = mock(ServiceInstancePersistence.class);
    private final ServiceInstanceReadAccessImpl access = new ServiceInstanceReadAccessImpl(persistence);

    @Test
    void readsWithTheRightsOfTheCaller() {
        var readable = UUID.randomUUID();
        when(persistence.getById(any(), any(), any())).thenReturn(Optional.empty());
        when(persistence.getById(eq(readable), any(), eq(AccessMode.READ)))
                .thenReturn(Optional.of(mock(ServiceInstance.class)));
        var user = new JwtAuthenticationToken(Jwt.withTokenValue("t").header("alg", "none")
                .subject(UUID.randomUUID().toString()).build());

        assertThat(access.mayRead(readable, user)).isTrue();
        assertThat(access.mayRead(UUID.randomUUID(), user)).isFalse();
        assertThat(access.mayRead(null, user)).isFalse();
        assertThat(access.mayRead(readable, new TestingAuthenticationToken("key", "k"))).isFalse();
    }
}
