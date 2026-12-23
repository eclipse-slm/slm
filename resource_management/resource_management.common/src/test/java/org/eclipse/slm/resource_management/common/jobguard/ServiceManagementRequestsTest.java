package org.eclipse.slm.resource_management.common.jobguard;

import com.sun.net.httpserver.HttpServer;
import org.eclipse.slm.common.keycloak.client.KeycloakServiceClient;
import org.eclipse.slm.resource_management.common.change_plans.ResourceChangePlan;
import org.eclipse.slm.resource_management.common.jobguard.ResourceChangeApprovals.Approval;
import org.eclipse.slm.resource_management.common.jobguard.ResourceChangeProposals.ProposalRefusedException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The requests to the service management over HTTP: path, token, body, answer and errors. */
class ServiceManagementRequestsTest {

    private final UUID id = UUID.randomUUID();
    private final KeycloakServiceClient keycloak = mock(KeycloakServiceClient.class);
    private HttpServer server;
    private String url;
    private int status = 200;
    private String answer;
    private String request;
    private String requestBody;
    private String authorization;

    @BeforeEach
    void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            request = exchange.getRequestMethod() + " " + exchange.getRequestURI();
            requestBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            authorization = exchange.getRequestHeaders().getFirst("Authorization");
            var bytes = answer.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        url = "http://127.0.0.1:" + server.getAddress().getPort() + "/service-management";
        when(keycloak.getJwtAuthentication()).thenReturn(new JwtAuthenticationToken(
                Jwt.withTokenValue("rm-token").header("alg", "none").subject("rm").build()));
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    void asksForTheChangeControlOfSeveralResources() {
        var client = new RestChangeControlClient(url, keycloak);
        answer = "{\"underChangeControl\": [\"" + id + "\"]}";
        assertThat(client.underChangeControl(List.of(id, UUID.randomUUID()))).containsExactly(id);
        assertThat(request).isEqualTo("POST /service-management/change-management/resources/checks");
        assertThat(requestBody).contains("resourceIds", id.toString());
        assertThat(authorization).isEqualTo("Bearer rm-token");
        answer = "{}";
        assertThatThrownBy(() -> client.underChangeControl(List.of(id))).isInstanceOf(IllegalStateException.class);
        assertThat(client.underChangeControl(List.of())).isEmpty();
    }

    @Test
    void asksForTheApproval() {
        answer = """
                {"changeRequestId": "%s", "targetRef": "resource-job:7", "contentHash": "h", "executing": true,
                 "emergency": false}
                """.formatted(id);
        assertThat(new RestResourceChangeApprovals(url, keycloak).approvalOf(id, "resource-job:7", "h"))
                .isEqualTo(Approval.EXECUTING);
        assertThat(request).isEqualTo("GET /service-management/change-management/resource-changes/" + id);
        assertThat(authorization).isEqualTo("Bearer rm-token");
    }

    @Test
    void proposesAPlan() {
        var proposals = new RestResourceChangeProposals(url, keycloak);
        var plan = new ResourceChangePlan("firmware-rollout", "7", "Firmware 2.0", "alice",
                ResourceJobKind.FIRMWARE_UPDATE, List.of(), null, "h");
        status = 201;
        answer = "{\"id\": \"" + id + "\", \"title\": \"Firmware 2.0\"}";
        assertThat(proposals.propose(plan, "Rule nightly")).isEqualTo(id);
        assertThat(request).isEqualTo("POST /service-management/change-requests");
        assertThat(requestBody).contains("\"FIRMWARE_UPDATE\"", "\"firmware-rollout:7\"", "Rule nightly");
        assertThat(authorization).isEqualTo("Bearer rm-token");
        for (var refused : new int[] {400, 403, 404, 409}) {
            status = refused;
            assertThatThrownBy(() -> proposals.propose(plan, "x")).isInstanceOf(ProposalRefusedException.class);
        }
        for (var other : new int[] {401, 429, 500, 503}) {
            status = other;
            assertThatThrownBy(() -> proposals.propose(plan, "x"))
                    .isNotInstanceOf(ProposalRefusedException.class).isInstanceOf(RuntimeException.class);
        }
    }

    @Test
    void aServiceManagementThatDoesNotAnswerIsNotWaitedForForever() throws Exception {
        try (var silent = new java.net.ServerSocket(0)) {
            var client = ServiceManagementRequests.restClient("http://localhost:" + silent.getLocalPort(),
                    java.time.Duration.ofMillis(300));
            org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(java.time.Duration.ofSeconds(10),
                    () -> org.assertj.core.api.Assertions.assertThatThrownBy(
                            () -> client.get().uri("/x").retrieve().toBodilessEntity())
                            .isInstanceOf(org.springframework.web.client.ResourceAccessException.class));
        }
    }
}
