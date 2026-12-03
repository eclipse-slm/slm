package org.eclipse.slm.ansible_service.service.app.context;

import com.sun.net.httpserver.HttpServer;
import feign.Request;
import feign.RetryableException;
import org.eclipse.slm.ansible_service.service.app.SilentHttpServer;
import org.eclipse.slm.ansible_service.service.app.security.JobIdentity;
import org.eclipse.slm.common.credentials.exceptions.CredentialNotFoundException;
import org.eclipse.slm.common.vault.client.VaultClient;
import org.eclipse.slm.common.vault.client.VaultClientFactory;
import org.eclipse.slm.common.vault.client.VaultClientKv;
import org.eclipse.slm.common.vault.client.auth.VaultAuthentication;
import org.eclipse.slm.common.vault.client.auth.VaultTokenAuthentication;
import org.eclipse.slm.common.vault.model.kv.KvSecrets;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class VaultSecretReaderFactoryTest {

    private final VaultClientFactory vaultClientFactory = mock(VaultClientFactory.class);
    private final VaultClient client = mock(VaultClient.class);
    private final VaultClientKv kv = mock(VaultClientKv.class);
    private final AtomicInteger logins = new AtomicInteger();
    private final List<String> loginJwts = new ArrayList<>();
    private final List<VaultAuthentication> createdWith = new ArrayList<>();

    private final VaultSecretReaderFactory factory = new VaultSecretReaderFactory(vaultClientFactory,
            jwt -> {
                logins.incrementAndGet();
                loginJwts.add(jwt);
                return "hvs.client-token";
            },
            auth -> {
                createdWith.add(auth);
                return client;
            }, List.of());

    private static KvSecrets secrets(Map<String, String> data) {
        var s = mock(KvSecrets.class);
        when(s.getData()).thenReturn(data);
        return s;
    }

    private static JobIdentity user() {
        return new JobIdentity("alice", "https://kc/realms/slm", "user-jwt", false);
    }

    @Test
    void userReaderLogsInLazilyOnceAndReadsWithClientToken() {
        when(client.kv(anyString())).thenReturn(kv);
        var found = secrets(Map.of("k", "v"));
        when(kv.getSecretsOfPath(anyString())).thenReturn(Optional.of(found), Optional.empty());

        var reader = factory.create(user());
        assertThat(logins).hasValue(0);

        reader.kv("registries", "a");
        reader.kv("git", "b");
        assertThatThrownBy(() -> reader.credential(UUID.randomUUID())).isInstanceOf(CredentialNotFoundException.class);
        reader.kv("registries", "c");

        assertThat(logins).hasValue(1);
        assertThat(loginJwts).containsExactly("user-jwt");
        assertThat(createdWith).singleElement()
                .isInstanceOfSatisfying(VaultTokenAuthentication.class,
                        a -> assertThat(a.getToken()).isEqualTo("hvs.client-token"));
    }

    @Test
    void callerSecretEnginesAreReadWithTheAdminClientAndNeverLogInForThem() {
        var admin = mock(VaultClient.class);
        var adminKv = mock(VaultClientKv.class);
        when(vaultClientFactory.createAdminClient()).thenReturn(admin);
        when(admin.kv("service-repositories")).thenReturn(adminKv);
        var repoSecret = secrets(Map.of("password", "pw"));
        var otherSecret = secrets(Map.of("a", "b"));
        when(adminKv.getSecretsOfPath("vendor_1/2")).thenReturn(Optional.of(repoSecret));
        when(client.kv("resources")).thenReturn(kv);
        when(kv.getSecretsOfPath("x")).thenReturn(Optional.of(otherSecret));
        var routed = new VaultSecretReaderFactory(vaultClientFactory, jwt -> {
            logins.incrementAndGet();
            return "hvs.client-token";
        }, auth -> client, List.of("/Service-Repositories"));

        var reader = routed.create(user());

        assertThat(reader.kv("service-repositories", "vendor_1/2")).contains(Map.of("password", "pw"));
        assertThat(logins).hasValue(0);
        assertThat(reader.kv("resources", "x")).contains(Map.of("a", "b"));
        assertThat(logins).hasValue(1);
    }

    @Test
    void eachReaderLogsInSeparately() {
        when(client.kv(anyString())).thenReturn(kv);
        when(kv.getSecretsOfPath(anyString())).thenReturn(Optional.empty());

        factory.create(user()).kv("e", "p");
        factory.create(user()).kv("e", "p");

        assertThat(logins).hasValue(2);
    }

    @Test
    void failedLoginIsRetriedOnNextRead() {
        var attempts = new AtomicInteger();
        var flaky = new VaultSecretReaderFactory(vaultClientFactory, jwt -> {
            if (attempts.incrementAndGet() == 1) throw new IllegalStateException("vault down");
            return "hvs.t";
        }, auth -> client, List.of());
        when(client.kv(anyString())).thenReturn(kv);
        when(kv.getSecretsOfPath(anyString())).thenReturn(Optional.empty());

        var reader = flaky.create(user());
        assertThatThrownBy(() -> reader.kv("e", "p")).isInstanceOf(IllegalStateException.class);
        assertThat(reader.kv("e", "p")).isEmpty();
        assertThat(attempts).hasValue(2);
    }

    @Test
    void systemReaderUsesAdminClientWithoutJwtLogin() {
        when(vaultClientFactory.createAdminClient()).thenReturn(client);
        when(client.kv("registries")).thenReturn(kv);
        var found = secrets(Map.of("k", "v"));
        when(kv.getSecretsOfPath("a")).thenReturn(Optional.of(found));

        var reader = factory.create(new JobIdentity("svc", "https://kc/realms/slm", null, true));

        assertThat(reader.kv("registries", "a")).contains(Map.of("k", "v"));
        assertThat(logins).hasValue(0);
        assertThat(createdWith).isEmpty();
    }

    @Test
    void systemReaderIsCreatedLazily() {
        factory.create(new JobIdentity("svc", "iss", null, true));
        verify(vaultClientFactory, never()).createAdminClient();
    }

    @Test
    void nullKvDataIsTreatedAsEmptyMap() {
        when(client.kv("registries")).thenReturn(kv);
        var empty = secrets(null);
        when(kv.getSecretsOfPath("a")).thenReturn(Optional.of(empty));

        assertThat(factory.create(user()).kv("registries", "a")).contains(Map.of());
    }

    @Test
    void kvDataToleratesNullValuesAndIsUnmodifiable() {
        var data = new HashMap<String, String>();
        data.put("k", null);
        when(client.kv("registries")).thenReturn(kv);
        var withNulls = secrets(data);
        when(kv.getSecretsOfPath("a")).thenReturn(Optional.of(withNulls));

        var result = factory.create(user()).kv("registries", "a").orElseThrow();

        assertThat(result).containsEntry("k", null);
        assertThatThrownBy(() -> result.put("x", "y")).isInstanceOf(UnsupportedOperationException.class);
    }

    // --- JWT login: bounded timeouts, never retried

    @Test
    void jwtLoginUsesBoundedTimeouts() {
        assertThat(VaultSecretReaderFactory.LOGIN_OPTIONS.connectTimeoutMillis()).isEqualTo(3_000);
        assertThat(VaultSecretReaderFactory.LOGIN_OPTIONS.readTimeoutMillis()).isEqualTo(15_000);
    }

    @Test
    void unansweredJwtLoginFailsAfterTheReadTimeoutWithoutRetry() throws Exception {
        try (var server = new SilentHttpServer()) {
            var start = System.nanoTime();
            assertThatThrownBy(() -> VaultSecretReaderFactory.loginWithJwt(server.url(), "user-jwt",
                    new Request.Options(1, TimeUnit.SECONDS, 1, TimeUnit.SECONDS, true)))
                    .isInstanceOf(RetryableException.class);
            var elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);

            assertThat(elapsedMillis).isBetween(900L, 5000L);
            assertThat(server.connections()).isEqualTo(1);
        }
    }

    @Test
    void jwtLoginPostsTheJwtAndReturnsTheClientToken() throws Exception {
        var bodies = new CopyOnWriteArrayList<String>();
        var paths = new CopyOnWriteArrayList<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            paths.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath());
            bodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            var response = ("{\"auth\":{\"client_token\":\"hvs.from-login\",\"accessor\":\"a\",\"policies\":[],"
                    + "\"lease_duration\":60,\"renewable\":true}}").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        server.start();
        try {
            var token = VaultSecretReaderFactory.loginWithJwt("http://127.0.0.1:" + server.getAddress().getPort(),
                    "user-jwt");

            assertThat(token).isEqualTo("hvs.from-login");
            assertThat(paths).containsExactly("POST /v1/auth/jwt/login");
            assertThat(bodies).singleElement().satisfies(b -> assertThat(b).contains("\"jwt\"").contains("user-jwt"));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void putKvMergesWithExistingKeysAndLogsInOnce() {
        when(client.kv(anyString())).thenReturn(kv);
        var existing = secrets(Map.of("keep", "1", "kube_conf", "old"));
        when(kv.getSecretsOfPath("c1")).thenReturn(Optional.of(existing));
        var reader = factory.create(user());

        reader.ensureAuthenticated();
        reader.putKv("resources", "c1", Map.of("kube_conf", "new"));

        assertThat(logins.get()).isEqualTo(1);
        verify(kv).addSecretsToKvEngine("c1", Map.of("keep", "1", "kube_conf", "new"));
    }

    @Test
    void putKvCreatesMissingSecret() {
        when(client.kv(anyString())).thenReturn(kv);
        when(kv.getSecretsOfPath("c1")).thenReturn(Optional.empty());

        factory.create(user()).putKv("resources", "c1", Map.of("a", "b"));

        verify(kv).addSecretsToKvEngine("c1", Map.of("a", "b"));
    }
}
