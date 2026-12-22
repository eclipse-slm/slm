package org.eclipse.slm.resource_management.common.execution_targets;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import feign.Request;
import feign.Response;
import org.eclipse.slm.common.restclient.feign.FeignResponseException;
import org.eclipse.slm.resource_management.common.remote_access.RemoteAccessDTOReadMinimal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.Map;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExecutionTargetsRestControllerTest {

    private final UUID resourceId = UUID.randomUUID();
    private final List<String> usedJwts = new ArrayList<>();

    private final ExecutionTargetsLookupsFactory lookupsFactory = jwtAuthenticationToken -> {
        usedJwts.add(jwtAuthenticationToken.getToken().getTokenValue());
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

        var response = controller.resolveExecutionTargets(ExecutionTargetsRequestDTO.ofResource(resourceId, null, Set.of("ssh")));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(usedJwts).isEmpty();
    }

    @Test
    void missingAuthenticationIsForbidden() {
        var response = controller.resolveExecutionTargets(ExecutionTargetsRequestDTO.ofResource(resourceId, null, Set.of("ssh")));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void jwtAuthenticationResolvesWithTokenValue() {
        var jwt = Jwt.withTokenValue("token-123").header("alg", "none").subject("user").build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));

        var response = controller.resolveExecutionTargets(ExecutionTargetsRequestDTO.ofResource(resourceId, null, Set.of("ssh")));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(usedJwts).containsExactly("token-123");
    }

    @Test
    void severalResourcesAreResolvedWithCallersToken() {
        authenticate();
        var other = UUID.randomUUID();
        var jwts = new ArrayList<String>();
        ExecutionTargetsLookupsFactory factory = jwtAuthenticationToken -> {
            jwts.add(jwtAuthenticationToken.getToken().getTokenValue());
            return new ExecutionTargetsResolver.Lookups() {
                @Override
                public Optional<ResourceAddress> resourceAddress(UUID id) {
                    return Optional.of(new ResourceAddress(id.equals(other) ? "10.0.0.6" : "10.0.0.5", null));
                }

                @Override
                public List<RemoteAccessDTOReadMinimal> remoteAccesses(UUID nodeId) {
                    return List.of(new RemoteAccessDTOReadMinimal(UUID.randomUUID(), UUID.randomUUID(), "u", 22,
                            org.eclipse.slm.resource_management.common.remote_access.ConnectionType.ssh, "group/credential"));
                }

                @Override
                public List<ServiceInstance> serviceInstances(String serviceName) {
                    return List.of();
                }
            };
        };

        var response = new ExecutionTargetsRestController(factory, new ExecutionTargetsResolver()).resolveExecutionTargets(
                new ExecutionTargetsRequestDTO(
                        List.of(new ExecutionTargetResourceDTO(resourceId), new ExecutionTargetResourceDTO(other)), null, Set.of("ssh")));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().hosts()).extracting(ExecutionTargetHostDTO::name).containsExactly("10.0.0.5", "10.0.0.6");
        assertThat(response.getBody().capabilitySecrets()).isNull();
        assertThat(jwts).containsExactly("token-123");
    }

    @Test
    void accessDeniedOnAnAdditionalResourceIsRethrown() {
        authenticate();
        var other = UUID.randomUUID();
        var denied = feignError(403);
        ExecutionTargetsLookupsFactory factory = jwt -> new ExecutionTargetsResolver.Lookups() {
            @Override
            public Optional<ResourceAddress> resourceAddress(UUID id) {
                if (id.equals(other)) {
                    throw denied;
                }
                return Optional.of(new ResourceAddress("10.0.0.5", null));
            }

            @Override
            public List<RemoteAccessDTOReadMinimal> remoteAccesses(UUID nodeId) {
                return List.of(new RemoteAccessDTOReadMinimal(UUID.randomUUID(), UUID.randomUUID(), "u", 22,
                        org.eclipse.slm.resource_management.common.remote_access.ConnectionType.ssh, "group/credential"));
            }

            @Override
            public List<ServiceInstance> serviceInstances(String serviceName) {
                return List.of();
            }
        };

        assertThatThrownBy(() -> new ExecutionTargetsRestController(factory, new ExecutionTargetsResolver())
                .resolveExecutionTargets(new ExecutionTargetsRequestDTO(
                        List.of(new ExecutionTargetResourceDTO(resourceId), new ExecutionTargetResourceDTO(other)), null, Set.of("ssh"))))
                .isSameAs(denied);
    }

    // ---------------------------------------------------------------- no secrets in logs

    private static final String SECRET = "Bearer secret-token-xyz";

    private static FeignResponseException feignError(int status) {
        var headers = Map.<String, Collection<String>>of("Authorization", List.of(SECRET));
        var request = Request.create(Request.HttpMethod.GET, "http://consul/v1/catalog", headers, null,
                StandardCharsets.UTF_8, null);
        var response = Response.builder().status(status).reason("x").request(request).headers(Map.of()).build();
        return new FeignResponseException("lookup", response, "body " + SECRET);
    }

    private ExecutionTargetsRestController failingController(RuntimeException error) {
        ExecutionTargetsLookupsFactory failing = jwt -> { throw error; };
        return new ExecutionTargetsRestController(failing, new ExecutionTargetsResolver());
    }

    private static ListAppender<ILoggingEvent> captureLogs() {
        var logger = (Logger) LoggerFactory.getLogger(ExecutionTargetsRestController.class);
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        logger.setLevel(Level.DEBUG);
        return appender;
    }

    private static void releaseLogs(ListAppender<ILoggingEvent> appender) {
        ((Logger) LoggerFactory.getLogger(ExecutionTargetsRestController.class)).detachAppender(appender);
    }

    private void authenticate() {
        var jwt = Jwt.withTokenValue("token-123").header("alg", "none").subject("user").build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
    }

    @Test
    void feignErrorIsRethrownAndLoggedWithoutExceptionOrMessage() {
        authenticate();
        var error = feignError(503);
        var appender = captureLogs();
        try {
            assertThatThrownBy(() -> failingController(error)
                    .resolveExecutionTargets(ExecutionTargetsRequestDTO.ofResource(resourceId, null, Set.of("ssh"))))
                    .isSameAs(error);

            assertThat(appender.list).singleElement().satisfies(event -> {
                assertThat(event.getThrowableProxy()).isNull();
                assertThat(event.getFormattedMessage())
                        .contains("FeignResponseException").contains("503").contains(resourceId.toString())
                        .doesNotContain("secret-token-xyz").doesNotContain("Bearer");
            });
        } finally {
            releaseLogs(appender);
        }
    }

    @Test
    void wrappedErrorIsLoggedWithClassAndStatusOnly() {
        authenticate();
        var error = new IllegalStateException("wrapped " + SECRET, feignError(401));
        var appender = captureLogs();
        try {
            assertThatThrownBy(() -> failingController(error)
                    .resolveExecutionTargets(ExecutionTargetsRequestDTO.ofResource(resourceId, "svc", Set.of("ssh"))))
                    .isSameAs(error);

            assertThat(appender.list).singleElement().satisfies(event -> {
                assertThat(event.getThrowableProxy()).isNull();
                assertThat(event.getFormattedMessage()).contains("IllegalStateException").contains("401")
                        .doesNotContain("secret-token-xyz");
            });
        } finally {
            releaseLogs(appender);
        }
    }

    @Test
    void expectedErrorsAreRethrownWithoutLogging() {
        authenticate();
        var error = new ExecutionTargetNotFoundException("no target");
        var appender = captureLogs();
        try {
            assertThatThrownBy(() -> failingController(error)
                    .resolveExecutionTargets(ExecutionTargetsRequestDTO.ofResource(resourceId, null, Set.of("ssh"))))
                    .isSameAs(error);
            assertThat(appender.list).isEmpty();
        } finally {
            releaseLogs(appender);
        }
    }
}
