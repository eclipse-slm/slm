package org.eclipse.slm.service_management.features.service_deployment.impl.jobs;

import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestAction;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestType;
import org.eclipse.slm.service_management.features.change_requests.api.guard.ChangeRequestExecutionScope;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class RequestChannelTest {

    private static final JwtAuthenticationToken SYSTEM = new JwtAuthenticationToken(Jwt.withTokenValue("t")
            .header("alg", "none").subject("sm").claim("azp", "service_management").build());

    private static ChangeRequestExecutionScope.Execution execution(String requestedVia) {
        return new ChangeRequestExecutionScope.Execution(UUID.randomUUID(), ChangeRequestType.STANDARD, Set.of(),
                Set.of(), "alice", ChangeRequestAction.UPDATE, null, requestedVia);
    }

    @Test
    void outsideAChangeRequestTheClientOfTheToken() {
        assertThat(RequestChannel.of(SYSTEM)).isEqualTo("service_management");
    }

    @Test
    void withinAChangeRequestTheClientItWasMadeWith() {
        assertThat(ChangeRequestExecutionScope.runAs(execution("mcp-server"), () -> RequestChannel.of(SYSTEM)))
                .isEqualTo("mcp-server");
        assertThat(ChangeRequestExecutionScope.runAs(execution(null), () -> RequestChannel.of(SYSTEM)))
                .isEqualTo("service_management");
    }
}
