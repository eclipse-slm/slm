package org.eclipse.slm.ansible_service.service.app.context;

import org.eclipse.slm.ansible_service.service.app.security.JobIdentity;
import org.eclipse.slm.common.credentials.model.Credential;
import org.eclipse.slm.common.credentials.persistence.VaultCredentialRepository;
import org.eclipse.slm.common.restclient.feign.FeignClientFactory;
import org.eclipse.slm.common.vault.client.VaultClient;
import org.eclipse.slm.common.vault.client.VaultClientFactory;
import org.eclipse.slm.common.vault.client.apiclients.VaultApiClientAuth;
import org.eclipse.slm.common.vault.client.auth.VaultAuthentication;
import org.eclipse.slm.common.vault.client.auth.VaultTokenAuthentication;
import org.eclipse.slm.common.vault.model.auth.JwtLoginRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Creates {@link VaultSecretReader}s: system jobs use the admin client, user jobs log in with their JWT.
 *
 * <p>{@code VaultJwtAuthentication} of common.vault performs a JWT login on <em>every</em> request (its interceptor
 * logs in per call). Therefore user readers log in once, lazily on the first read, via the Vault JWT auth endpoint
 * and use the resulting client token ({@link VaultTokenAuthentication}) for all reads of that job. The token is
 * only held by the reader and expires with its Vault TTL; it is not revoked explicitly.
 */
@Component
public class VaultSecretReaderFactory {

    private final VaultClientFactory vaultClientFactory;
    private final Function<String, String> jwtLogin;
    private final Function<VaultAuthentication, VaultClient> clientCreator;

    @Autowired
    public VaultSecretReaderFactory(VaultClientFactory vaultClientFactory) {
        this(vaultClientFactory, jwt -> loginWithJwt(vaultClientFactory.getVaultUrl(), jwt), vaultClientFactory::createClient);
    }

    /** @param jwtLogin exchanges a JWT for a Vault client token */
    VaultSecretReaderFactory(VaultClientFactory vaultClientFactory, Function<String, String> jwtLogin,
                             Function<VaultAuthentication, VaultClient> clientCreator) {
        this.vaultClientFactory = vaultClientFactory;
        this.jwtLogin = jwtLogin;
        this.clientCreator = clientCreator;
    }

    /** Same login call as common.vault's VaultJwtAuthRequestInterceptor, but performed once. */
    static String loginWithJwt(String vaultUrl, String jwt) {
        var url = vaultUrl.endsWith("/v1") ? vaultUrl : vaultUrl + "/v1";
        var auth = FeignClientFactory.createClient(VaultApiClientAuth.class, url).loginWithJwt(new JwtLoginRequest(jwt));
        if (auth == null || auth.getAuth() == null) {
            throw new IllegalStateException("Vault JWT login returned no auth");
        }
        return auth.getAuth().getClientToken();
    }

    public VaultSecretReader create(JobIdentity identity) {
        Supplier<VaultClient> client = identity.system()
                ? lazy(this.vaultClientFactory::createAdminClient)
                : lazy(() -> this.clientCreator.apply(new VaultTokenAuthentication(this.jwtLogin.apply(identity.bearerToken()))));
        return new ClientSecretReader(client);
    }

    /** Memoizes successful results; a failure is not cached so the next read retries. */
    private static <T> Supplier<T> lazy(Supplier<T> supplier) {
        return new Supplier<>() {
            private T value;

            @Override
            public synchronized T get() {
                if (this.value == null) {
                    this.value = supplier.get();
                }
                return this.value;
            }
        };
    }

    private record ClientSecretReader(Supplier<VaultClient> client) implements VaultSecretReader {

        @Override
        public Credential credential(UUID credentialId) {
            return new VaultCredentialRepository(this.client.get()).findCredentialOrThrow(credentialId);
        }

        @Override
        public Optional<Map<String, String>> kv(String engine, String path) {
            // LinkedHashMap instead of Map.copyOf: tolerates null values from Vault JSON; null data means no keys.
            return this.client.get().kv(engine).getSecretsOfPath(path)
                    .map(s -> s.getData() == null
                            ? Map.<String, String>of()
                            : Collections.unmodifiableMap(new LinkedHashMap<>(s.getData())));
        }

        @Override
        public String toString() {
            return "VaultSecretReader";
        }
    }
}
