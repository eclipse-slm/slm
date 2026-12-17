package org.eclipse.slm.service_management.features.autonomy_policies.impl.changerequests;

import org.eclipse.slm.service_management.features.autonomy_policies.impl.CurrentActor;
import org.eclipse.slm.service_management.features.change_requests.api.spi.AgentRecognizer;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ApproverResolver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CurrentActorTest {

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private static CurrentActor actor(ApproverResolver resolver) {
        return actor(resolver, null);
    }

    @SuppressWarnings("unchecked")
    private static CurrentActor actor(ApproverResolver resolver, AgentRecognizer recognizer) {
        ObjectProvider<ApproverResolver> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(resolver);
        ObjectProvider<AgentRecognizer> agents = mock(ObjectProvider.class);
        when(agents.getIfAvailable()).thenReturn(recognizer);
        return new CurrentActor(provider, agents);
    }

    private static void login(String... authorities) {
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("u", "p", authorities));
    }

    @Test
    void approverOfTheRiskClassMayApproveAgentsNever() {
        var resolver = mock(ApproverResolver.class);
        when(resolver.canApprove(eq(1), any())).thenReturn(true);
        when(resolver.canApprove(eq(2), any())).thenReturn(false);
        var actor = actor(resolver);

        login("ROLE_slm-user", "ROLE_shift-lead");
        assertThat(actor.mayApprovePolicies(1)).isTrue();
        assertThat(actor.mayApprovePolicies(2)).isFalse();

        login("ROLE_slm-user", "ROLE_slm-agent", "ROLE_slm-admin");
        assertThat(actor.mayApprovePolicies(0)).isFalse();

        login("ROLE_slm-admin");
        assertThat(actor(null).mayApprovePolicies(3)).isTrue();
    }

    @Test
    void apiKeysAndRecognizedAgentsNeverApproveAdminsSwitchBackOn() {
        login("ROLE_slm-admin", "API_KEY");
        assertThat(actor(null).mayApprovePolicies(0)).isFalse();
        assertThat(actor(null).isAdminPerson()).isFalse();

        // e.g. a service account with the admin role: the change requests recognize it as an agent
        login("ROLE_slm-admin");
        var recognizer = mock(AgentRecognizer.class);
        when(recognizer.isAgent(any())).thenReturn(true);
        assertThat(actor(null, recognizer).mayApprovePolicies(0)).isFalse();
        assertThat(actor(null, recognizer).isAdminPerson()).isFalse();
        assertThat(actor(null).isAdminPerson()).isTrue();

        // without change requests: the device role counts as agent too
        login("ROLE_slm-admin", "ROLE_slm-device");
        assertThat(actor(null).isAgent()).isTrue();
    }

    private static void loginJwt(String subject, String azp, String... roles) {
        var jwt = org.springframework.security.oauth2.jwt.Jwt.withTokenValue("t").header("alg", "none")
                .subject(subject).claim("azp", azp).build();
        SecurityContextHolder.getContext().setAuthentication(
                new org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken(jwt,
                        java.util.Arrays.stream(roles)
                                .map(r -> new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_" + r))
                                .toList()));
    }

    @Test
    void actorOfADeviceIsTheClientOfItsServiceInstance() {
        var instance = java.util.UUID.randomUUID();
        loginJwt("service-account-user-id", "slm-service-" + instance, "slm-device");
        assertThat(actor(null).id()).isEqualTo("slm-service-" + instance);

        // persons and devices not bound to an instance: the subject
        loginJwt("person-id", "ui", "slm-user");
        assertThat(actor(null).id()).isEqualTo("person-id");
        loginJwt("other-id", "edge-guard", "slm-device");
        assertThat(actor(null).id()).isEqualTo("other-id");
    }
}
