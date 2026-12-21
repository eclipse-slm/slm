package org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances;

import org.eclipse.slm.common.access.AccessGrant;
import org.eclipse.slm.common.access.AccessLevel;
import org.eclipse.slm.common.access.AccessMode;
import org.eclipse.slm.service_management.features.service_deployment.api.provenance.ChangeLogActorType;
import org.eclipse.slm.service_management.features.service_deployment.api.provenance.ChangeLogEntry;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstanceAccessGrantRequest;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstanceAccessLevel;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstanceAccessSubjectType;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstanceNotFoundException;
import org.eclipse.slm.service_management.features.service_deployment.impl.provenance.ChangeLogServiceImpl;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ServiceInstanceAccessHandlerTest {

    private final ServiceInstancesHandler instances = mock(ServiceInstancesHandler.class);
    private final ServiceInstancePersistence persistence = mock(ServiceInstancePersistence.class);
    private final AccessSubjectDirectory directory = mock(AccessSubjectDirectory.class);
    private final ChangeLogServiceImpl changeLog = mock(ChangeLogServiceImpl.class);
    private final ServiceInstanceAccessHandler handler =
            new ServiceInstanceAccessHandler(instances, persistence, directory, changeLog);
    private final UUID instanceId = UUID.randomUUID();

    private static JwtAuthenticationToken token(String userName) {
        var jwt = Jwt.withTokenValue("t").header("alg", "none").subject("sub-" + userName)
                .claim("preferred_username", userName).claim("azp", "ui").build();
        return new JwtAuthenticationToken(jwt, List.of());
    }

    private void owners(String... owners) {
        when(persistence.getOwnerGroups(instanceId)).thenReturn(Set.of(owners));
    }

    @Test
    void readingNeedsReadAccessAndDescribesTheSubjects() throws Exception {
        when(persistence.getGrants(instanceId)).thenReturn(List.of(
                new AccessGrant("/userGroups/team-a", AccessLevel.OWNER),
                new AccessGrant("/users/sa-1", AccessLevel.READ)));
        when(directory.describe("/userGroups/team-a")).thenReturn(new AccessSubjectDirectory.Subject(
                "/userGroups/team-a", ServiceInstanceAccessSubjectType.GROUP, "/userGroups/team-a"));
        when(directory.describe("/users/sa-1")).thenReturn(new AccessSubjectDirectory.Subject(
                "/users/sa-1", ServiceInstanceAccessSubjectType.CLIENT, "slm-service-x"));

        var grants = handler.getAccess(token("alice"), instanceId);

        verify(instances).getServiceInstanceOfUser(eq(instanceId), any(), eq(AccessMode.READ));
        assertThat(grants).extracting("subject", "accessLevel", "subjectType", "displayName").containsExactly(
                org.assertj.core.groups.Tuple.tuple("/userGroups/team-a", ServiceInstanceAccessLevel.OWNER,
                        ServiceInstanceAccessSubjectType.GROUP, "/userGroups/team-a"),
                org.assertj.core.groups.Tuple.tuple("/users/sa-1", ServiceInstanceAccessLevel.READ,
                        ServiceInstanceAccessSubjectType.CLIENT, "slm-service-x"));
    }

    @Test
    void grantingNeedsWriteAccessResolvesTheClientAndIsLogged() throws Exception {
        owners("/userGroups/team-a");
        when(persistence.getGrants(instanceId)).thenReturn(List.of());
        when(directory.resolve(ServiceInstanceAccessSubjectType.CLIENT, "edge-guard")).thenReturn(
                new AccessSubjectDirectory.Subject("/users/sa-guard", ServiceInstanceAccessSubjectType.CLIENT, "edge-guard"));

        var grant = handler.grant(token("alice"), instanceId, new ServiceInstanceAccessGrantRequest(
                ServiceInstanceAccessSubjectType.CLIENT, "edge-guard", ServiceInstanceAccessLevel.READ));

        verify(instances).getServiceInstanceOfUser(eq(instanceId), any(), eq(AccessMode.WRITE));
        verify(persistence).grant(instanceId, "/users/sa-guard", AccessLevel.READ);
        assertThat(grant.getSubject()).isEqualTo("/users/sa-guard");
        var entry = ArgumentCaptor.forClass(ChangeLogEntry.class);
        verify(changeLog).appendBySlm(eq(instanceId), entry.capture());
        assertThat(entry.getValue().getAction()).isEqualTo(ServiceInstanceAccessHandler.ACCESS_CHANGED);
        assertThat(entry.getValue().getActor().getType()).isEqualTo(ChangeLogActorType.HUMAN);
        assertThat(entry.getValue().getDetails()).containsEntry("subject", "/users/sa-guard")
                .containsEntry("from", "NONE").containsEntry("to", "READ").containsEntry("via", "ui");
    }

    @Test
    void withoutWriteAccessNothingChanges() throws Exception {
        when(instances.getServiceInstanceOfUser(eq(instanceId), any(), eq(AccessMode.WRITE)))
                .thenThrow(new ServiceInstanceNotFoundException(instanceId));

        assertThatThrownBy(() -> handler.grant(token("agent"), instanceId, new ServiceInstanceAccessGrantRequest(
                ServiceInstanceAccessSubjectType.USER, "agent", ServiceInstanceAccessLevel.OWNER)))
                .isInstanceOf(ServiceInstanceNotFoundException.class);
        assertThatThrownBy(() -> handler.revoke(token("agent"), instanceId, "/userGroups/team-a"))
                .isInstanceOf(ServiceInstanceNotFoundException.class);
        verify(persistence, never()).grant(any(), any(), any());
        verify(persistence, never()).revoke(any(), any());
    }

    @Test
    void theLastOwnerCannotBeDowngradedOrRemoved() {
        owners("/userGroups/team-a");
        when(directory.resolve(ServiceInstanceAccessSubjectType.GROUP, "/userGroups/team-a")).thenReturn(
                new AccessSubjectDirectory.Subject("/userGroups/team-a", ServiceInstanceAccessSubjectType.GROUP, null));

        assertThatThrownBy(() -> handler.grant(token("alice"), instanceId, new ServiceInstanceAccessGrantRequest(
                ServiceInstanceAccessSubjectType.GROUP, "/userGroups/team-a", ServiceInstanceAccessLevel.OPERATE)))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        assertThatThrownBy(() -> handler.revoke(token("alice"), instanceId, "/userGroups/team-a"))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        verify(persistence, never()).grant(any(), any(), any());
        verify(persistence, never()).revoke(any(), any());
    }

    @Test
    void revokingASubjectWithoutOwnEntryIsNotFound() {
        owners("/userGroups/team-a");
        when(persistence.getGrants(instanceId)).thenReturn(List.of());
        when(persistence.revoke(instanceId, "/users/nobody")).thenReturn(false);

        assertThatThrownBy(() -> handler.revoke(token("alice"), instanceId, "/users/nobody"))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    @Test
    void changesByServiceAccountsAreLoggedAsAgent() throws Exception {
        owners("/userGroups/team-a", "/users/sa-admin-agent");
        when(persistence.getGrants(instanceId)).thenReturn(List.of(new AccessGrant("/users/sa-1", AccessLevel.READ)));
        when(persistence.revoke(instanceId, "/users/sa-1")).thenReturn(true);
        when(directory.describe("/users/sa-1")).thenReturn(new AccessSubjectDirectory.Subject(
                "/users/sa-1", ServiceInstanceAccessSubjectType.CLIENT, "agent-1"));

        handler.revoke(token("service-account-admin-agent"), instanceId, "/users/sa-1");

        var entry = ArgumentCaptor.forClass(ChangeLogEntry.class);
        verify(changeLog).appendBySlm(eq(instanceId), entry.capture());
        assertThat(entry.getValue().getActor().getType()).isEqualTo(ChangeLogActorType.AGENT);
        assertThat(entry.getValue().getDetails()).containsEntry("from", "READ").containsEntry("to", "NONE");
    }
}
