package org.eclipse.slm.resource_management.features.capabilities.execution_targets;

import org.eclipse.slm.common.access.AccessMode;
import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.resource_management.common.remote_access.RemoteAccessManager;
import org.eclipse.slm.resource_management.common.resources.ResourcesManager;
import org.eclipse.slm.resource_management.features.capabilities.persistence.CapabilityServiceQueryService;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A job only needs to execute on a resource: the lookups ask for {@link AccessMode#EXECUTE}, never for the default
 * (write) access, so the system role (jobs without user token) can run jobs but not change or delete anything.
 */
class ResourceManagementExecutionTargetsLookupsTest {

    private final ResourcesManager resourcesManager = mock(ResourcesManager.class);
    private final RemoteAccessManager remoteAccessManager = mock(RemoteAccessManager.class);
    private final UserContext system = new UserContext(Set.of(), false, "", true);
    private final JwtAuthenticationToken jwt = new JwtAuthenticationToken(
            Jwt.withTokenValue("t").header("alg", "none").claim("sub", "sa").build());
    private final ResourceManagementExecutionTargetsLookups lookups = new ResourceManagementExecutionTargetsLookups(
            resourcesManager, remoteAccessManager, mock(CapabilityServiceQueryService.class), system, jwt);

    @Test
    void resourceAddressIsLookedUpForExecute() {
        var id = UUID.randomUUID();
        when(resourcesManager.getResourceById(eq(id), eq(system), eq(AccessMode.EXECUTE))).thenReturn(Optional.empty());

        lookups.resourceAddress(id);

        verify(resourcesManager).getResourceById(id, system, AccessMode.EXECUTE);
        verify(resourcesManager, never()).getResourceById(any(UUID.class), any(UserContext.class));
    }

    @Test
    void remoteAccessesAreLookedUpForExecute() {
        var id = UUID.randomUUID();

        lookups.remoteAccesses(id);

        verify(remoteAccessManager).getRemoteAccessesOfResource(id, jwt, AccessMode.EXECUTE);
        verify(remoteAccessManager, never()).getRemoteAccessesOfResource(id, jwt);
    }
}
