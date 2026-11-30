package org.eclipse.slm.common.keycloak.client;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.reactive.function.client.WebClient;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class KeycloakServiceClientTest {

    private HttpServer server;
    private final List<String> bodies = new CopyOnWriteArrayList<>();
    private final List<String> contentTypes = new CopyOnWriteArrayList<>();
    private final CountDownLatch neverAnswer = new CountDownLatch(1);
    private volatile boolean answer = true;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool());
        server.createContext("/", exchange -> {
            bodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            contentTypes.add(exchange.getRequestHeaders().getFirst("Content-Type"));
            if (!answer) {
                try {
                    neverAnswer.await(30, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            var response = "{\"access_token\":\"tok-1\",\"token_type\":\"Bearer\"}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        neverAnswer.countDown();
        server.stop(0);
    }

    private String tokenUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/realms/slm/protocol/openid-connect/token";
    }

    private static Map<String, String> parseForm(String body) {
        var form = new HashMap<String, String>();
        for (var pair : body.split("&")) {
            var kv = pair.split("=", 2);
            form.put(URLDecoder.decode(kv[0], StandardCharsets.UTF_8),
                    kv.length > 1 ? URLDecoder.decode(kv[1], StandardCharsets.UTF_8) : "");
        }
        return form;
    }

    @Test
    void formValuesAreUrlEncoded() {
        var token = KeycloakServiceClient.fetchAccessToken(WebClient.create(), tokenUrl(), "my client+id",
                "s3cr&t+=%x y", Duration.ofSeconds(5));

        assertThat(token).isEqualTo("tok-1");
        assertThat(contentTypes).singleElement().asString().startsWith("application/x-www-form-urlencoded");
        assertThat(parseForm(bodies.get(0))).containsExactlyInAnyOrderEntriesOf(Map.of(
                "client_id", "my client+id",
                "client_secret", "s3cr&t+=%x y",
                "grant_type", "client_credentials"));
    }

    @Test
    void unansweredTokenRequestFailsAfterTheTimeout() {
        answer = false;

        var start = System.nanoTime();
        assertThatThrownBy(() -> KeycloakServiceClient.fetchAccessToken(WebClient.create(), tokenUrl(), "c", "s",
                Duration.ofSeconds(1)))
                .isInstanceOf(RuntimeException.class);
        var elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);

        assertThat(elapsedMillis).isBetween(900L, 20000L);
    }

    @Test
    void tokenRequestIsBoundedToTenSeconds() {
        assertThat(KeycloakServiceClient.TOKEN_REQUEST_TIMEOUT).isEqualTo(Duration.ofSeconds(10));
    }

    @Test
    void unknownIssuerFailsInsteadOfFallingBackToTheFirstRealm() {
        var registration = org.mockito.Mockito.mock(org.eclipse.slm.common.keycloak.config.MultiTenantKeycloakRegistration.class);
        var client = new KeycloakServiceClient(registration);

        assertThatThrownBy(() -> client.getJwtAuthentication("https://other/auth/realms/x"))
                .isInstanceOf(IllegalStateException.class);
        assertThat(client.knowsIssuer("https://other/auth/realms/x")).isFalse();
        org.mockito.Mockito.verify(registration, org.mockito.Mockito.never()).getFirstOidcConfig();
    }
}
