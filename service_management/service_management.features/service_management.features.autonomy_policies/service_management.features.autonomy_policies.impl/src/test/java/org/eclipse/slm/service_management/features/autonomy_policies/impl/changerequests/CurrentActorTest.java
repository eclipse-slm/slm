package org.eclipse.slm.service_management.features.autonomy_policies.impl.changerequests;

import org.eclipse.slm.service_management.features.autonomy_policies.impl.CurrentActor;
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

    @SuppressWarnings("unchecked")
    private static CurrentActor actor(ApproverResolver resolver) {
        ObjectProvider<ApproverResolver> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(resolver);
        return new CurrentActor(provider);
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
}
