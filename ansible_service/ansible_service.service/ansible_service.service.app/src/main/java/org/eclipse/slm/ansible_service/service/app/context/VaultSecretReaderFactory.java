package org.eclipse.slm.ansible_service.service.app.context;

import org.eclipse.slm.ansible_service.service.app.security.JobIdentity;
import org.eclipse.slm.common.credentials.model.Credential;
import org.eclipse.slm.common.credentials.persistence.VaultCredentialRepository;
import com.fasterxml.jackson.module.kotlin.KotlinModule;
import feign.Feign;
import feign.Request;
import feign.Retryer;
import feign.jackson.JacksonDecoder;
import feign.jackson.JacksonEncoder;
import org.eclipse.slm.common.restclient.feign.ResponseErrorDecoder;
import org.eclipse.slm.common.vault.client.VaultClient;
import org.eclipse.slm.common.vault.client.VaultClientFactory;
import org.eclipse.slm.common.vault.client.apiclients.VaultApiClientAuth;
import org.eclipse.slm.common.vault.client.auth.VaultAuthentication;
import org.eclipse.slm.common.vault.client.auth.VaultTokenAuthentication;
import org.eclipse.slm.common.vault.model.auth.JwtLoginRequest;
import org.eclipse.slm.ansible_service.service.app.config.AnsibleServiceProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.Collection;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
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

    /** Timeouts of the JWT login: connect 3 s, read 15 s (like the resource management lookup). */
    static final Request.Options LOGIN_OPTIONS = new Request.Options(3, TimeUnit.SECONDS, 15, TimeUnit.SECONDS, true);

    private final VaultClientFactory vaultClientFactory;
    private final Function<String, String> jwtLogin;
    private final Function<VaultAuthentication, VaultClient> clientCreator;
    private final Set<String> callerSecretEngines;

    @Autowired
    public VaultSecretReaderFactory(VaultClientFactory vaultClientFactory, AnsibleServiceProperties properties) {
        this(vaultClientFactory, jwt -> loginWithJwt(vaultClientFactory.getVaultUrl(), jwt), vaultClientFactory::createClient,
                properties.requireSecurity().callerSecretEngines());
    }

    /**
     * @param jwtLogin            exchanges a JWT for a Vault client token
     * @param callerSecretEngines engines whose KV reads of user jobs use the admin client
     */
    VaultSecretReaderFactory(VaultClientFactory vaultClientFactory, Function<String, String> jwtLogin,
                             Function<VaultAuthentication, VaultClient> clientCreator,
                             Collection<String> callerSecretEngines) {
        this.vaultClientFactory = vaultClientFactory;
        this.jwtLogin = jwtLogin;
        this.clientCreator = clientCreator;
        var engines = new HashSet<String>();
        for (var engine : callerSecretEngines) {
            engines.add(normalizeEngine(engine));
        }
        this.callerSecretEngines = Set.copyOf(engines);
    }

    private static String normalizeEngine(String engine) {
        return engine.strip().replaceAll("^/+", "").split("/", 2)[0].strip().toLowerCase(Locale.ROOT);
    }

    /**
     * Same login call as common.vault's VaultJwtAuthRequestInterceptor, but performed once, with bounded timeouts
     * ({@link #LOGIN_OPTIONS}) and never retried.
     */
    static String loginWithJwt(String vaultUrl, String jwt) {
        return loginWithJwt(vaultUrl, jwt, LOGIN_OPTIONS);
    }

    static String loginWithJwt(String vaultUrl, String jwt, Request.Options options) {
        var url = vaultUrl.endsWith("/v1") ? vaultUrl : vaultUrl + "/v1";
        var auth = authClient(url, options).loginWithJwt(new JwtLoginRequest(jwt));
        if (auth == null || auth.getAuth() == null) {
            throw new IllegalStateException("Vault JWT login returned no auth");
        }
        return auth.getAuth().getClientToken();
    }

    /**
     * Built like {@code FeignClientFactory.createClient} (Jackson with Kotlin module, {@link ResponseErrorDecoder}),
     * which offers no timeouts or retry settings, plus {@code options} and {@link Retryer#NEVER_RETRY}.
     */
    private static VaultApiClientAuth authClient(String url, Request.Options options) {
        return Feign.builder()
                .decoder(new JacksonDecoder(List.of(new KotlinModule.Builder().build())))
                .encoder(new JacksonEncoder())
                .errorDecoder(new ResponseErrorDecoder())
                .options(options)
                .retryer(Retryer.NEVER_RETRY)
                .target(VaultApiClientAuth.class, url);
    }

    public VaultSecretReader create(JobIdentity identity) {
        Supplier<VaultClient> client = identity.system()
                ? lazy(this.vaultClientFactory::createAdminClient)
                : lazy(() -> this.clientCreator.apply(new VaultTokenAuthentication(this.jwtLogin.apply(identity.bearerToken()))));
        var reader = new ClientSecretReader(client);
        if (identity.system() || this.callerSecretEngines.isEmpty()) {
            return reader;
        }
        var admin = new ClientSecretReader(lazy(this.vaultClientFactory::createAdminClient));
        return new RoutingSecretReader(reader, admin, this.callerSecretEngines);
    }

    /**
     * Reads the KV engines of {@code callerSecretEngines} with the admin client (data of the platform that users have no
     * Vault policy for) and everything else with the identity of the user.
     */
    private record RoutingSecretReader(VaultSecretReader user, VaultSecretReader admin,
                                       Set<String> callerSecretEngines) implements VaultSecretReader {

        @Override
        public Credential credential(UUID credentialId) {
            return this.user.credential(credentialId);
        }

        @Override
        public Optional<Map<String, String>> kv(String engine, String path) {
            return (this.callerSecretEngines.contains(normalizeEngine(engine)) ? this.admin : this.user).kv(engine, path);
        }

        @Override
        public void ensureAuthenticated() {
            this.user.ensureAuthenticated();
        }

        @Override
        public void putKv(String engine, String path, Map<String, String> data) {
            this.user.putKv(engine, path, data);
        }

        @Override
        public String toString() {
            return "VaultSecretReader";
        }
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
        public void ensureAuthenticated() {
            this.client.get();
        }

        @Override
        public void putKv(String engine, String path, Map<String, String> data) {
            var kv = this.client.get().kv(engine);
            var merged = new LinkedHashMap<String, String>();
            kv.getSecretsOfPath(path).ifPresent(s -> {
                if (s.getData() != null) {
                    merged.putAll(s.getData());
                }
            });
            merged.putAll(data);
            kv.addSecretsToKvEngine(path, merged);
        }

        @Override
        public String toString() {
            return "VaultSecretReader";
        }
    }
}
