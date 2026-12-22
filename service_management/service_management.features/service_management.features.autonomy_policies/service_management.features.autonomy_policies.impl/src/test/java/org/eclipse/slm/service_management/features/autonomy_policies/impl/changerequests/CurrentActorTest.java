package org.eclipse.slm.service_management.features.autonomy_policies.impl.changerequests;

import org.eclipse.slm.service_management.features.autonomy_policies.impl.CurrentActor;
import org.eclipse.slm.service_management.features.change_requests.api.spi.AgentRecognizer;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ApproverResolver;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ResourceReadAccess;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ServiceInstanceReadAccess;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Set;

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
        return new CurrentActor(provider, agents, mock(ObjectProvider.class), mock(ObjectProvider.class));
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
    @SuppressWarnings("unchecked")
    void readsTargetsOnlyIfEveryOneIsReadable() {
        var resource = java.util.UUID.randomUUID();
        var foreignResource = java.util.UUID.randomUUID();
        var instance = java.util.UUID.randomUUID();
        var foreignInstance = java.util.UUID.randomUUID();
        ObjectProvider<ResourceReadAccess> resources = mock(ObjectProvider.class);
        ObjectProvider<ServiceInstanceReadAccess> instances = mock(ObjectProvider.class);
        var actor = new CurrentActor(mock(ObjectProvider.class), mock(ObjectProvider.class), resources, instances);
        login("ROLE_slm-user");
        // no access check available: closed
        assertThat(actor.mayReadTargets(Set.of(resource), Set.of())).isFalse();
        assertThat(actor.mayReadTargets(Set.of(), Set.of(instance))).isFalse();

        when(resources.getIfAvailable()).thenReturn((ids, caller) -> Set.of(resource));
        when(instances.getIfAvailable()).thenReturn((id, caller) -> id.equals(instance));
        assertThat(actor.mayReadTargets(Set.of(resource), Set.of(instance))).isTrue();
        assertThat(actor.mayReadTargets(Set.of(resource, foreignResource), Set.of(instance))).isFalse();
        assertThat(actor.mayReadTargets(Set.of(resource), Set.of(instance, foreignInstance))).isFalse();

        SecurityContextHolder.clearContext();
        assertThat(actor.mayReadTargets(Set.of(resource), Set.of(instance))).isFalse();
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
}
