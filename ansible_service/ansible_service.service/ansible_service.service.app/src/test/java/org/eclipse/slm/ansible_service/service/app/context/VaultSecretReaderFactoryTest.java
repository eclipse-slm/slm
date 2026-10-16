package org.eclipse.slm.ansible_service.service.app.context;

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
            });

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
        }, auth -> client);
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
}
