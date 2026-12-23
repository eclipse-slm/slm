package org.eclipse.slm.notification_service.communication.websocket.config;
import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.*;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.*;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.simp.stomp.*;
import org.springframework.messaging.support.*;
import java.net.InetSocketAddress;
import java.util.*;
import org.eclipse.slm.common.keycloak.config.MultiTenantKeycloakRegistration;
import org.eclipse.slm.common.keycloak.config.jwt.IssuerProperties;
import org.springframework.security.access.AccessDeniedException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class AuthorizationSocketInterceptorTest {
    @Test void acceptsOnlyConfiguredIssuers() throws Exception {
        var key = new RSAKeyGenerator(2048).keyID("k").generate();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var iss = "http://127.0.0.1:" + server.getAddress().getPort() + "/realm";
        server.createContext("/", e -> {
            var path = e.getRequestURI().getPath();
            var body = (path.endsWith("jwks") ? new JWKSet(key.toPublicJWK()).toString()
                : "{\"issuer\":\"" + iss + "\",\"jwks_uri\":\"" + iss + "/jwks\",\"subject_types_supported\":[\"public\"]}").getBytes();
            e.getResponseHeaders().add("Content-Type", "application/json");
            e.sendResponseHeaders(200, body.length); e.getResponseBody().write(body); e.close(); });
        server.start();
        try {
            var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("k").build(),
                new JWTClaimsSet.Builder().issuer(iss).subject("user-id").expirationTime(new Date(System.currentTimeMillis() + 60000)).build());
            jwt.sign(new RSASSASigner(key));
            var accessor = StompHeaderAccessor.create(StompCommand.CONNECT);
            accessor.setNativeHeader("Authorization", "Bearer " + jwt.serialize());
            accessor.setNativeHeader("Issuer", iss);
            accessor.setLeaveMutable(true);
            var message = MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
            var registration = mock(MultiTenantKeycloakRegistration.class);
            var interceptor = new AuthorizationSocketInterceptor(registration);
            assertThrows(AccessDeniedException.class, () -> interceptor.preSend(message, null));
            assertNull(accessor.getUser());

            var issuer = new IssuerProperties();
            issuer.setUri(java.net.URI.create(iss).toURL());
            when(registration.getIssuers()).thenReturn(List.of(issuer));
            interceptor.preSend(message, null);
            assertEquals("user-id", accessor.getUser().getName());
        } finally { server.stop(0); }
    }
}
