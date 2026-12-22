package org.eclipse.slm.service_management.features.service_deployment.impl.gates;

import com.sun.net.httpserver.HttpServer;
import org.eclipse.slm.resource_management.service.client.ResourceManagementClientFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.cloud.client.loadbalancer.LoadBalancerClient;
import org.springframework.cloud.openfeign.support.FeignHttpMessageConverters;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.eclipse.slm.service_management.features.service_deployment.impl.ServiceJobTestData.USER_TOKEN;
import static org.eclipse.slm.service_management.features.service_deployment.impl.ServiceJobTestData.jwt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The request to the resource management over HTTP: path, token, answer and errors. */
class ResourceManagementProductionWindowsTest {

    private final UUID resourceId = UUID.randomUUID();
    private final UUID profileId = UUID.randomUUID();
    private HttpServer server;
    private ProductionWindows windows;
    private int status = 200;
    private String body;
    private String requestUri;
    private String authorization;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            requestUri = exchange.getRequestURI().toString();
            authorization = exchange.getRequestHeaders().getFirst("Authorization");
            var bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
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
        windows = new ResourceManagementProductionWindows(factory, () -> jwt());
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    private String state(String profile) {
        return """
                {"resourceId": "%s", "profileId": %s, "open": false, "detail": "closed", "openUntil": null,
                 "nextWindowStart": "2026-12-24T22:00:00Z", "timeoutMinutes": 90, "pollIntervalSeconds": 30}
                """.formatted(resourceId, profile);
    }

    @Test
    void readsTheStateOfTheAssignedWindowWithTheServiceAccount() {
        body = state('"' + profileId.toString() + '"');

        var state = windows.stateOf(resourceId);

        assertThat(requestUri).isEqualTo("/resources/production-windows/resources/" + resourceId + "/state");
        assertThat(authorization).isEqualTo("Bearer " + USER_TOKEN);
        assertThat(state.profileId()).isEqualTo(profileId);
        assertThat(state.open()).isFalse();
        assertThat(state.nextWindowStart()).isEqualTo(Instant.parse("2026-12-24T22:00:00Z"));
        assertThat(state.timeoutMinutes()).isEqualTo(90);
        assertThat(state.pollIntervalSeconds()).isEqualTo(30);
    }

    @Test
    void asksForTheProfileOfAWaitingJob() {
        body = state('"' + profileId.toString() + '"');
        assertThat(windows.stateOf(resourceId, profileId)).isPresent();
        assertThat(requestUri).endsWith("/state?profileId=" + profileId);
    }

    @Test
    void onlyGoneMeansThatTheProfileWasDeleted() {
        body = "{}";
        status = 410;
        assertThat(windows.stateOf(resourceId, profileId)).isEmpty();
        for (var other : new int[] {401, 403, 404, 500, 503}) {
            status = other;
            assertThatThrownBy(() -> windows.stateOf(resourceId, profileId))
                    .isInstanceOf(ProductionWindows.UnavailableException.class);
            assertThatThrownBy(() -> windows.stateOf(resourceId))
                    .isInstanceOf(ProductionWindows.UnavailableException.class);
        }
    }

    @Test
    void errorsDoNotContainTheToken() {
        body = "{}";
        status = 500;
        assertThatThrownBy(() -> windows.stateOf(resourceId)).hasNoCause()
                .hasMessageNotContaining(USER_TOKEN);
    }

    @Test
    void anAnswerWithoutTheWaitingProfileIsNoOpenWindow() {
        body = "{\"open\": true}";
        assertThatThrownBy(() -> windows.stateOf(resourceId, profileId))
                .isInstanceOf(ProductionWindows.UnavailableException.class);
    }

    @Test
    void unreachableResourceManagementIsUnavailable() {
        server.stop(0);
        assertThatThrownBy(() -> windows.stateOf(resourceId))
                .isInstanceOf(ProductionWindows.UnavailableException.class);
    }
}
