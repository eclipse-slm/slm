package org.eclipse.slm.service_management.features.change_requests.impl;

import org.eclipse.slm.resource_management.common.change_plans.ResourceChangePlanOutcome;
import com.sun.net.httpserver.HttpServer;
import org.eclipse.slm.resource_management.common.change_plans.ResourceChangePlanStatus;
import org.eclipse.slm.resource_management.common.jobguard.ResourceJobKind;
import org.eclipse.slm.resource_management.service.client.ResourceManagementClientFactory;
import org.eclipse.slm.service_management.features.change_requests.impl.ResourceChangePlans.PlanRef;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.cloud.client.loadbalancer.LoadBalancerClient;
import org.springframework.cloud.openfeign.support.FeignHttpMessageConverters;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The requests to the resource management over HTTP: path, token, body, answer and errors. */
class ResourceChangePlansTest {

    private static final PlanRef REF = new PlanRef("resource-job", "7");

    private final UUID changeRequestId = UUID.randomUUID();
    private HttpServer server;
    private ResourceChangePlans plans;
    private int status = 200;
    private String answer = "";
    private String request;
    private String requestBody;
    private String authorization;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            request = exchange.getRequestMethod() + " " + exchange.getRequestURI();
            requestBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            authorization = exchange.getRequestHeaders().getFirst("Authorization");
            var bytes = answer.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        var converters = mock(FeignHttpMessageConverters.class);
        when(converters.getConverters()).thenReturn(List.of(new JacksonJsonHttpMessageConverter()));
        var beanFactory = new DefaultListableBeanFactory();
        beanFactory.registerSingleton("feignHttpMessageConverters", converters);
        var factory = new ResourceManagementClientFactory(mock(LoadBalancerClient.class),
                beanFactory.getBeanProvider(FeignHttpMessageConverters.class));
        ReflectionTestUtils.setField(factory, "resourceManagementBaseUrl",
                "http://127.0.0.1:" + server.getAddress().getPort());
        plans = new ResourceChangePlans(factory, () -> new JwtAuthenticationToken(
                Jwt.withTokenValue("system-token").header("alg", "none").subject("sm").build()));
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    void readsPlanAndStatus() {
        var resource = UUID.randomUUID();
        answer = """
                {"type": "resource-job", "id": "7", "title": "Install", "requesterId": "alice",
                 "kind": "CAPABILITY_INSTALL", "items": [{"resourceId": "%s", "subject": "Docker", "subjectId": null,
                 "fromVersion": null, "toVersion": "28"}], "scheduledAt": "2026-12-24T22:00:00Z", "contentHash": "h"}
                """.formatted(resource);
        var plan = plans.plan(REF).orElseThrow();
        assertThat(request).isEqualTo("GET /resources/change-plans/resource-job/7");
        assertThat(authorization).isEqualTo("Bearer system-token");
        assertThat(plan.kind()).isEqualTo(ResourceJobKind.CAPABILITY_INSTALL);
        assertThat(plan.items().get(0).resourceId()).isEqualTo(resource);
        assertThat(plan.scheduledAt()).isEqualTo(Instant.parse("2026-12-24T22:00:00Z"));

        answer = "{\"progress\": \"FAILED\", \"detail\": \"no space\"}";
        assertThat(plans.status(REF)).contains(ResourceChangePlanStatus.failed("no space"));
        assertThat(request).endsWith("/change-plans/resource-job/7/status");
    }

    @Test
    void startsAndEnds() {
        status = 204;
        assertThat(plans.start(REF, changeRequestId)).isTrue();
        assertThat(request).isEqualTo("POST /resources/change-plans/resource-job/7/start");
        assertThat(requestBody).contains(changeRequestId.toString());
        assertThat(plans.end(REF, changeRequestId, ResourceChangePlanOutcome.REJECTED, "rejected")).isTrue();
        assertThat(request).endsWith("/end");
        assertThat(requestBody).contains(changeRequestId.toString(), "REJECTED", "rejected");
    }

    @Test
    void missingPlanDiffersFromAnUnreachableResourceManagement() {
        status = 404;
        assertThat(plans.plan(REF)).isEmpty();
        assertThat(plans.status(REF)).isEmpty();
        assertThat(plans.start(REF, changeRequestId)).isFalse();
        status = 409;
        assertRefused(() -> plans.start(REF, changeRequestId), HttpStatus.CONFLICT);
        for (var other : new int[] {401, 403, 500, 503}) {
            status = other;
            assertRefused(() -> plans.plan(REF), HttpStatus.SERVICE_UNAVAILABLE);
            assertRefused(() -> plans.end(REF, changeRequestId, ResourceChangePlanOutcome.REJECTED, "x"), HttpStatus.SERVICE_UNAVAILABLE);
            assertRefused(() -> plans.executableBy("alice", List.of(UUID.randomUUID())), HttpStatus.SERVICE_UNAVAILABLE);
        }
    }

    private static void assertRefused(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, HttpStatus status) {
        assertThatThrownBy(call).isInstanceOfSatisfying(ResponseStatusException.class, e -> {
            assertThat(e.getStatusCode()).isEqualTo(status);
            assertThat(e.getReason()).doesNotContain("system-token");
            assertThat(e.getCause()).isNull();
        });
    }
}
