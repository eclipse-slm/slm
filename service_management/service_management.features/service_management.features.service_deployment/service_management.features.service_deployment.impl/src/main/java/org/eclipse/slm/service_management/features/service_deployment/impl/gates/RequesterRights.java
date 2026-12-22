package org.eclipse.slm.service_management.features.service_deployment.impl.gates;

import org.eclipse.slm.common.access.AccessMode;
import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.common.keycloak.config.KeycloakAdminClient;
import org.eclipse.slm.common.keycloak.config.KeycloakUserAccess;
import org.eclipse.slm.common.restserver.access.SlmOperatorAccess;
import org.eclipse.slm.common.restserver.access.SlmRoles;
import org.eclipse.slm.resource_management.common.resources.ResourceAccessCheckRequest;
import org.eclipse.slm.resource_management.service.client.ResourceManagementClientFactory;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedJobStartRefusedException;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedJobType;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedServiceJob;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancePersistence;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

import java.util.Objects;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * A job that waited starts with the service account of the service management, so the rights its requester had when
 * they requested it are checked again before the start, against Keycloak and the access policies: the role
 * {@code slm-operator} (not an agent or device) and the access to the service instance, for a deployment to the target
 * resource. Jobs of a change request are not checked: they were authorised by its approval, and the requester may be
 * an agent, which never starts jobs itself.
 */
@Component
public class RequesterRights {

    private final KeycloakAdminClient keycloakAdminClient;
    private final ServiceInstancePersistence serviceInstancePersistence;
    private final ResourceManagementClientFactory resourceManagementClientFactory;
    private final Supplier<JwtAuthenticationToken> systemAuthentication;

    public RequesterRights(KeycloakAdminClient keycloakAdminClient,
                           ServiceInstancePersistence serviceInstancePersistence,
                           ResourceManagementClientFactory resourceManagementClientFactory,
                           @Qualifier("systemAuthenticationSupplier") Supplier<JwtAuthenticationToken> systemAuthentication) {
        this.keycloakAdminClient = keycloakAdminClient;
        this.serviceInstancePersistence = serviceInstancePersistence;
        this.resourceManagementClientFactory = resourceManagementClientFactory;
        this.systemAuthentication = systemAuthentication;
    }

    /**
     * @throws GatedJobStartRefusedException with the reason, if the requester lost a right
     * @throws RuntimeException              if Keycloak or the resource management cannot be asked: the rights are
     *                                       unknown then, not lost
     */
    public void check(GatedServiceJob job) {
        if (job.getChangeRequestId() != null) {
            return;
        }
        var access = this.keycloakAdminClient.getUserAccess(job.getRequestedBy())
                .orElseThrow(() -> new GatedJobStartRefusedException("the requester was deleted or disabled"));
        switch (SlmOperatorAccess.decide(access.realmRoles())) {
            case AGENT_OR_DEVICE -> throw new GatedJobStartRefusedException("the requester is an agent or a device now");
            case NOT_OPERATOR -> throw new GatedJobStartRefusedException(
                    "the requester no longer has the role " + SlmRoles.OPERATOR);
            case ALLOWED -> {
            }
        }
        if (job.getType() == GatedJobType.DEPLOY) {
            this.checkTarget(job, access);
        } else if (this.serviceInstancePersistence.getByIdUnfiltered(job.getServiceInstanceId()).isPresent()
                && this.serviceInstancePersistence.getById(job.getServiceInstanceId(), contextOf(access),
                    AccessMode.EXECUTE).isEmpty()) {
            // a deleted instance fails the start itself, with a better message
            throw new GatedJobStartRefusedException("the requester no longer has access to the service instance");
        }
    }

    /** The access policies of resources and capability services belong to the resource management. */
    private void checkTarget(GatedServiceJob job, KeycloakUserAccess access) {
        var targets = Stream.of(job.getResourceId(), job.getDeploymentCapabilityServiceId())
                .filter(Objects::nonNull).distinct().toList();
        var accessible = this.resourceManagementClientFactory
                .createWithBearerTokenAuth(this.systemAuthentication.get().getToken().getTokenValue()).resources()
                .checkResourceAccessOfUser(access.userId(), new ResourceAccessCheckRequest(targets)).getBody();
        if (accessible == null) {
            throw new IllegalStateException("No answer of the resource management");
        }
        if (accessible.isEmpty()) {
            throw new GatedJobStartRefusedException("the requester no longer has access to the target resource");
        }
    }

    private static UserContext contextOf(KeycloakUserAccess access) {
        return new UserContext(access.groupPaths(), access.realmRoles().contains(SlmRoles.ADMIN), "",
                access.realmRoles().contains("slm-system"), access.userId());
    }
}
