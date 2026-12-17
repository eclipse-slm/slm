package org.eclipse.slm.service_management.features.service_deployment.impl.provenance;

import org.junit.jupiter.api.Test;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class InstanceProvenanceServiceTest {

    private final InstanceProvenanceRepository repository = mock(InstanceProvenanceRepository.class);
    private final InstanceProvenanceService service = new InstanceProvenanceService(repository);
    private final UUID id = UUID.randomUUID();

    private static JwtAuthenticationToken token(List<String> groups, String... roles) {
        var jwt = new Jwt("t", Instant.now(), Instant.now().plusSeconds(60), Map.of("alg", "none"),
                Map.of("sub", "user-1", "groups", groups));
        return new JwtAuthenticationToken(jwt, java.util.Arrays.stream(roles)
                .map(r -> (org.springframework.security.core.GrantedAuthority) new SimpleGrantedAuthority("ROLE_" + r)).toList());
    }

    private void owner(String... groups) {
        var row = new InstanceProvenanceEntity();
        row.setServiceInstanceId(id);
        row.setOwnerGroups(new java.util.ArrayList<>(List.of(groups)));
        when(repository.findById(id)).thenReturn(Optional.of(row));
    }

    @Test
    void ownerGroupMemberAndAdminMayReadOthersMayNot() {
        owner("/Org/A");
        assertThat(service.canRead(id, token(List.of("/Org/A")))).isTrue();
        assertThat(service.canRead(id, token(List.of("/Org/B")))).isFalse();
        assertThat(service.canRead(id, token(List.of(), "slm-admin"))).isTrue();
    }

    @Test
    void withoutAuthenticatedUserNobodyMayRead() {
        owner("/Org/A");
        assertThat(service.canRead(id, null)).isFalse();
        assertThat(service.canRead(id, () -> "someone")).isFalse();
    }

    @Test
    void unknownInstanceIsNotReadableForNormalUsers() {
        when(repository.findById(any(UUID.class))).thenReturn(Optional.empty());
        assertThat(service.canRead(id, token(List.of("/Org/A")))).isFalse();
    }
}
