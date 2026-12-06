package org.eclipse.slm.common.parent.service.config;

import org.eclipse.slm.common.keycloak.config.MultiTenantKeycloakRegistration;
import org.eclipse.slm.common.keycloak.config.jwt.JwtAuthenticationConverter;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * An exception annotated with {@link ResponseStatus} is reported through the servlet container's error dispatch to
 * {@code /error}. If that path requires authentication, the client sees 401 instead of the real status, because the
 * API key (or token) is not evaluated again for the error dispatch. This test runs against a real server, because
 * MockMvc does not perform the error dispatch.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        classes = ErrorPathAuthenticationTest.TestApplication.class,
        properties = {
                "security.api-key-auth.enabled=true",
                "security.api-key-auth.value=test-key",
                "security.auth-white-list=/public/**",
                "spring.cloud.consul.enabled=false",
                "spring.cloud.consul.config.enabled=false",
                "spring.cloud.consul.discovery.enabled=false",
                "spring.cloud.service-registry.auto-registration.enabled=false",
                "spring.config.import=",
                "spring.autoconfigure.exclude="
                        + "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration,"
                        + "org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration",
                "management.endpoint.health.validate-group-membership=false"
        })
class ErrorPathAuthenticationTest {

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @Import({WebSecurityConfig.class, ApiKeyAuthFilter.class, TestController.class})
    static class TestApplication {
    }

    @ResponseStatus(HttpStatus.NOT_FOUND)
    static class ThingNotFoundException extends Exception {
    }

    @RestController
    static class TestController {
        @GetMapping("/test/ok")
        String ok() {
            return "ok";
        }

        @GetMapping("/test/not-found")
        String notFound() throws ThingNotFoundException {
            throw new ThingNotFoundException();
        }
    }

    @MockitoBean
    MultiTenantKeycloakRegistration multiTenantKeycloakRegistration;

    @MockitoBean
    JwtAuthenticationConverter jwtAuthenticationConverter;

    @Value("${local.server.port}")
    int port;

    private int get(String path, String apiKey) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).GET();
        if (apiKey != null) {
            request.header("X-API-KEY", apiKey);
        }
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString()).statusCode();
    }

    @Test
    void validApiKeyReachesTheEndpoint() throws Exception {
        assertEquals(200, get("/test/ok", "test-key"));
    }

    @Test
    void missingApiKeyIsRejected() throws Exception {
        assertEquals(401, get("/test/ok", null));
    }

    @Test
    void wrongApiKeyIsRejected() throws Exception {
        assertEquals(401, get("/test/ok", "wrong"));
    }

    @Test
    void errorStatusOfAuthenticatedRequestIsNotReplacedBy401() throws Exception {
        assertEquals(404, get("/test/not-found", "test-key"));
    }

    @Test
    void unauthenticatedRequestToFailingEndpointIsStillRejected() throws Exception {
        assertEquals(401, get("/test/not-found", null));
    }
}
