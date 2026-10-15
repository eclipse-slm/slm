package org.eclipse.slm.resource_management.common.execution_targets;

import org.eclipse.slm.resource_management.common.remote_access.RemoteAccessDTOReadMinimal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class ExecutionTargetsRestControllerTest {

    private final UUID resourceId = UUID.randomUUID();
    private final List<String> usedJwts = new ArrayList<>();

    private final ExecutionTargetsLookupsFactory lookupsFactory = jwt -> {
        usedJwts.add(jwt);
        return new ExecutionTargetsResolver.Lookups() {
            @Override
            public Optional<ResourceAddress> resourceAddress(UUID id) {
                return Optional.of(new ResourceAddress("10.0.0.5", null));
            }

            @Override
            public List<RemoteAccessDTOReadMinimal> remoteAccesses(UUID nodeId) {
                return List.of();
            }

            @Override
            public List<ServiceInstance> serviceInstances(String serviceName) {
                return List.of();
            }
        };
    };

    private final ExecutionTargetsRestController controller =
            new ExecutionTargetsRestController(lookupsFactory, new ExecutionTargetsResolver());

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void nonJwtAuthenticationIsForbidden() {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("api-key-user", "secret", List.of()));

        var response = controller.resolveExecutionTargets(new ExecutionTargetsRequestDTO(resourceId, null, Set.of("ssh")));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(usedJwts).isEmpty();
    }

    @Test
    void missingAuthenticationIsForbidden() {
        var response = controller.resolveExecutionTargets(new ExecutionTargetsRequestDTO(resourceId, null, Set.of("ssh")));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void jwtAuthenticationResolvesWithTokenValue() {
        var jwt = Jwt.withTokenValue("token-123").header("alg", "none").subject("user").build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));

        var response = controller.resolveExecutionTargets(new ExecutionTargetsRequestDTO(resourceId, null, Set.of("ssh")));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().resourceId()).isEqualTo(resourceId);
        assertThat(usedJwts).containsExactly("token-123");
    }
}
