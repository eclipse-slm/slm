package org.eclipse.slm.service_management.features.service_deployment.impl.gates;

import org.eclipse.slm.common.access.AccessMode;
import org.eclipse.slm.common.keycloak.config.KeycloakAdminClient;
import org.eclipse.slm.common.keycloak.config.KeycloakUserAccess;
import org.eclipse.slm.resource_management.common.resources.ResourceAccessCheckRequest;
import org.eclipse.slm.resource_management.service.client.ResourceManagementClientFactory;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedJobStartRefusedException;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedJobType;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedServiceJob;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancePersistence;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstance;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class RequesterRightsTest {

    private final KeycloakAdminClient keycloak = mock(KeycloakAdminClient.class);
    private final ServiceInstancePersistence instances = mock(ServiceInstancePersistence.class);
    private final ResourceManagementClientFactory resourceManagement =
            mock(ResourceManagementClientFactory.class, Answers.RETURNS_DEEP_STUBS);
    private final RequesterRights rights = new RequesterRights(keycloak, instances, resourceManagement,
            () -> new JwtAuthenticationToken(Jwt.withTokenValue("sa").header("alg", "none").subject("sm").build()));
    private final UUID instanceId = UUID.randomUUID();
    private final UUID resourceId = UUID.randomUUID();
    private final UUID capabilityServiceId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        requesterHas("slm-user", "slm-operator");
        when(instances.getByIdUnfiltered(instanceId)).thenReturn(Optional.of(mock(ServiceInstance.class)));
        when(instances.getById(eq(instanceId), argThat(user -> user != null && "user-1".equals(user.getUserId())
                && user.getGroups().contains("/userGroups/line-1") && !user.isAdmin()), eq(AccessMode.EXECUTE)))
                .thenReturn(Optional.of(mock(ServiceInstance.class)));
    }

    private void requesterHas(String... roles) {
        when(keycloak.getUserAccess("user-1")).thenReturn(Optional.of(
                new KeycloakUserAccess("user-1", Set.of(roles), Set.of("/userGroups/line-1"))));
    }

    private void accessibleTargets(Set<UUID> ids) {
        when(resourceManagement.createWithBearerTokenAuth("sa").resources().checkResourceAccessOfUser("user-1",
                new ResourceAccessCheckRequest(List.of(resourceId, capabilityServiceId)))).thenReturn(ResponseEntity.ok(ids));
    }

    private GatedServiceJob job(GatedJobType type) {
        var job = new GatedServiceJob(UUID.randomUUID());
        job.setType(type);
        job.setServiceInstanceId(instanceId);
        job.setResourceId(resourceId);
        job.setDeploymentCapabilityServiceId(type == GatedJobType.DEPLOY ? capabilityServiceId : null);
        job.setRequestedBy("user-1");
        return job;
    }

    private void refused(GatedServiceJob job, String reason) {
        assertThatThrownBy(() -> rights.check(job)).isInstanceOf(GatedJobStartRefusedException.class)
                .hasMessageContaining(reason);
    }

    @Test
    void unchangedRightsPass() {
        assertThatCode(() -> rights.check(job(GatedJobType.UPDATE))).doesNotThrowAnyException();
        assertThatCode(() -> rights.check(job(GatedJobType.UNDEPLOY))).doesNotThrowAnyException();
        // one of both is enough, e.g. a capability service shared with a group
        accessibleTargets(Set.of(capabilityServiceId));
        assertThatCode(() -> rights.check(job(GatedJobType.DEPLOY))).doesNotThrowAnyException();
    }

    @Test
    void lostRoleOrUser() {
        requesterHas("slm-user");
        refused(job(GatedJobType.UPDATE), "slm-operator");
        requesterHas("slm-operator", "slm-device");
        refused(job(GatedJobType.UPDATE), "device");
        when(keycloak.getUserAccess("user-1")).thenReturn(Optional.empty());
        refused(job(GatedJobType.UPDATE), "deleted or disabled");
    }

    @Test
    void lostAccessToTheInstanceOrTheTarget() {
        when(instances.getById(eq(instanceId), any(), eq(AccessMode.EXECUTE))).thenReturn(Optional.empty());
        refused(job(GatedJobType.ROLLBACK), "service instance");
        accessibleTargets(Set.of());
        refused(job(GatedJobType.DEPLOY), "target resource");
    }

    @Test
    void jobsOfChangeRequestsWereAuthorisedByTheApproval() {
        var job = job(GatedJobType.UPDATE);
        job.setChangeRequestId(UUID.randomUUID());
        rights.check(job);
        verifyNoInteractions(keycloak);
    }

    @Test
    void unreachableKeycloakIsNotALostRight() {
        when(keycloak.getUserAccess("user-1")).thenThrow(new IllegalStateException("connection refused"));
        assertThatThrownBy(() -> rights.check(job(GatedJobType.UPDATE))).isInstanceOf(IllegalStateException.class);
    }
}
