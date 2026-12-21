package org.eclipse.slm.service_management.features.change_requests.impl;

import org.eclipse.slm.service_management.features.change_requests.api.ChangeControlSettings;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ChangeManagementRestControllerTest {

    private ChangeManagementRestController controller;

    @BeforeEach
    void setUp() {
        var riskClasses = mock(RiskClassService.class);
        when(riskClasses.getAll()).thenReturn(RiskClassService.DEFAULTS);
        var changeControl = mock(ChangeControlService.class);
        when(changeControl.getSettings()).thenReturn(new ChangeControlSettings(true, true, 1, 72, 1));
        controller = new ChangeManagementRestController(riskClasses, changeControl);
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private static void authenticate(String subject, String... roles) {
        var jwt = Jwt.withTokenValue("t").header("alg", "none").subject(subject).claim("preferred_username", subject)
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt,
                Stream.of(roles).map(r -> new SimpleGrantedAuthority("ROLE_" + r)).toList()));
    }

    @Test
    void personsWhoDecideSeeTheRules() {
        for (var role : List.of("slm-admin", "slm-operator", "slm-approver")) {
            authenticate("person", "slm-user", role);
            assertThat(controller.getRiskClasses().getBody()).isEqualTo(RiskClassService.DEFAULTS);
            assertThat(controller.getSettings().getBody()).isNotNull();
        }
    }

    @Test
    void othersSeeOnlyNamesAndRequiredApprovals() {
        authenticate("user", "slm-user");
        var riskClasses = controller.getRiskClasses().getBody();
        assertThat(riskClasses).extracting(rc -> rc.name()).containsExactly("Minimal", "Low", "High", "Critical");
        assertThat(riskClasses).extracting(rc -> rc.requiredApprovals()).containsExactly(0, 1, 2, 2);
        assertThat(riskClasses).allSatisfy(rc -> {
            assertThat(rc.approverRoles()).isEmpty();
            assertThat(rc.approverGroups()).isEmpty();
            assertThat(rc.autoApprove()).isFalse();
            assertThat(rc.agentsMayPropose()).isFalse();
        });
        assertThatThrownBy(() -> controller.getSettings()).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void agentsNeverSeeTheRulesWhateverTheirRoles() {
        authenticate("agent", "slm-user", "slm-operator", "slm-agent");
        assertThat(controller.getRiskClasses().getBody()).allSatisfy(rc -> assertThat(rc.approverRoles()).isEmpty());
        assertThatThrownBy(() -> controller.getSettings()).isInstanceOf(AccessDeniedException.class);

        // devices get slm-operator through the default role; service accounts count as agents
        authenticate("service-account-some-client", "slm-user", "slm-operator");
        assertThatThrownBy(() -> controller.getSettings()).isInstanceOf(AccessDeniedException.class);
        authenticate("device", "slm-user", "slm-operator", "slm-device");
        assertThatThrownBy(() -> controller.getSettings()).isInstanceOf(AccessDeniedException.class);
    }
}
