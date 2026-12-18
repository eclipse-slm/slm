package org.eclipse.slm.notification_service.communication.websocket.config;

import org.eclipse.slm.common.parent.service.config.ResourceServerJwtDecoders;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AuthorizationSocketInterceptorTest {

    private static final String ISSUER = "https://slm.example/auth/realms/fabos";

    private final ResourceServerJwtDecoders decoders = mock(ResourceServerJwtDecoders.class);

    private final AuthorizationSocketInterceptor interceptor = new AuthorizationSocketInterceptor(decoders);

    private static Message<byte[]> connect(String issuer) {
        var accessor = StompHeaderAccessor.create(StompCommand.CONNECT);
        accessor.addNativeHeader("Authorization", "Bearer token");
        accessor.addNativeHeader("Issuer", issuer);
        accessor.setLeaveMutable(true);
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }

    @Test
    void acceptsTokenOfConfiguredIssuer() {
        var decoder = mock(JwtDecoder.class);
        var jwt = Jwt.withTokenValue("token").header("alg", "RS256").subject("user").issuer(ISSUER)
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60)).build();
        when(decoder.decode("token")).thenReturn(jwt);
        when(decoders.forIssuer(ISSUER)).thenReturn(decoder);

        var message = connect(ISSUER);
        interceptor.preSend(message, mock(MessageChannel.class));

        var user = StompHeaderAccessor.wrap(message).getUser();
        assertThat(user).isInstanceOf(JwtAuthenticationToken.class);
    }

    @Test
    void rejectsIssuerThatIsNotConfigured() {
        when(decoders.forIssuer("https://attacker.example/realms/x"))
                .thenThrow(new JwtException("Issuer of the token is not accepted"));

        assertThatThrownBy(() -> interceptor.preSend(connect("https://attacker.example/realms/x"),
                mock(MessageChannel.class))).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void rejectsTokenThatFailsValidation() {
        var decoder = mock(JwtDecoder.class);
        when(decoder.decode("token")).thenThrow(new BadJwtException("audience"));
        when(decoders.forIssuer(ISSUER)).thenReturn(decoder);

        assertThatThrownBy(() -> interceptor.preSend(connect(ISSUER), mock(MessageChannel.class)))
                .isInstanceOf(AccessDeniedException.class);
    }
}
