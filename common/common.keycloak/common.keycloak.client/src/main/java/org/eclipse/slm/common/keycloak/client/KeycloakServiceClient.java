package org.eclipse.slm.common.keycloak.client;

import io.netty.handler.ssl.SslContext;
import io.netty.handler.ssl.SslContextBuilder;
import io.netty.handler.ssl.util.InsecureTrustManagerFactory;
import org.eclipse.slm.common.keycloak.config.KeycloakOidcConfig;
import org.eclipse.slm.common.keycloak.config.MultiTenantKeycloakRegistration;
import org.springframework.http.MediaType;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.reactive.function.BodyInserters;
import org.springframework.web.reactive.function.client.WebClient;
import org.eclipse.slm.common.utils.keycloak.CustomJwtDecoder;
import reactor.netty.http.client.HttpClient;
import reactor.netty.tcp.TcpClient;

import javax.net.ssl.SSLException;
import java.time.Duration;

@Component
public class KeycloakServiceClient {

    /** Upper bound of the token request; afterwards the request fails instead of blocking the caller forever. */
    static final Duration TOKEN_REQUEST_TIMEOUT = Duration.ofSeconds(10);

    private final MultiTenantKeycloakRegistration multiTenantKeycloakRegistration;

    public KeycloakServiceClient(MultiTenantKeycloakRegistration multiTenantKeycloakRegistration) {
        this.multiTenantKeycloakRegistration = multiTenantKeycloakRegistration;
    }
    
    /** Service-account token of the first configured realm. */
    public JwtAuthenticationToken getJwtAuthentication() throws SSLException {
        return getJwtAuthentication(this.multiTenantKeycloakRegistration.getFirstOidcConfig());
    }

    /**
     * Service-account token of the realm with the given issuer.
     *
     * @throws IllegalStateException if no configured realm has this issuer (no fallback to another realm)
     */
    public JwtAuthenticationToken getJwtAuthentication(String issuer) throws SSLException {
        var config = this.multiTenantKeycloakRegistration.getOidcConfigByIssuer(issuer);
        if (config == null) {
            throw new IllegalStateException("No Keycloak realm configured for the issuer");
        }
        return getJwtAuthentication(config);
    }

    /** Whether a realm with this issuer is configured. */
    public boolean knowsIssuer(String issuer) {
        return this.multiTenantKeycloakRegistration.getOidcConfigByIssuer(issuer) != null;
    }

    private JwtAuthenticationToken getJwtAuthentication(KeycloakOidcConfig config) throws SSLException {
        var authUrl = config.getAuthServerUrl();
        var realm = config.getRealm();
        var clientId = config.getResource();
        var clientSecret = config.getCredentials().getSecret();

        var tokenUrl = authUrl + "/realms/" + realm + "/protocol/openid-connect/token";

        SslContext sslContext = SslContextBuilder
                .forClient()
                .trustManager(InsecureTrustManagerFactory.INSTANCE)
                .build();
        TcpClient tcpClient = TcpClient.create().secure(sslContextSpec -> sslContextSpec.sslContext(sslContext));
        HttpClient httpClient = HttpClient.from(tcpClient);
        var webClientBuilder = WebClient.builder()
                .clientConnector(new ReactorClientHttpConnector(httpClient));
        var webClient = webClientBuilder.build();

        var accessToken = fetchAccessToken(webClient, tokenUrl, clientId, clientSecret, TOKEN_REQUEST_TIMEOUT);

        var issuerUrl = authUrl + "realms/" + realm;
        var jwtDecoder = CustomJwtDecoder.fromIssuer(issuerUrl);
        var jwt = jwtDecoder.decode(accessToken);
        return new JwtAuthenticationToken(jwt);
    }

    /**
     * Client credentials grant against {@code tokenUrl}. The form values are URL-encoded (secrets may contain
     * {@code &}, {@code +} or {@code =}); the request fails after {@code timeout} instead of blocking forever.
     */
    static String fetchAccessToken(WebClient webClient, String tokenUrl, String clientId, String clientSecret,
                                   Duration timeout) {
        var form = new LinkedMultiValueMap<String, String>();
        form.add("client_id", clientId);
        form.add("client_secret", clientSecret);
        form.add("grant_type", "client_credentials");
        return webClient.post()
                .uri(tokenUrl)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(BodyInserters.fromFormData(form))
                .retrieve()
                .bodyToMono(TokenResponse.class)
                .map(TokenResponse::getAccessToken)
                .block(timeout);
    }

    private static class TokenResponse {
        private String access_token;

        public String getAccessToken() { return access_token; }

        public void setAccess_token(String access_token) { this.access_token = access_token; }
    }
}
