package org.eclipse.slm.resource_management.features.capabilities.execution_targets;

import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.resource_management.common.execution_targets.ExecutionTargetsLookupsFactory;
import org.eclipse.slm.resource_management.common.execution_targets.ExecutionTargetsResolver;
import org.eclipse.slm.resource_management.common.remote_access.RemoteAccessManager;
import org.eclipse.slm.resource_management.common.resources.ResourcesManager;
import org.eclipse.slm.resource_management.features.capabilities.persistence.CapabilityServiceQueryService;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

/** DB-backed {@link ExecutionTargetsLookupsFactory}: resolves resource, remote-access and capability-service data
 * directly from the resource_management database instead of Consul. */
@Component
public class ResourceManagementExecutionTargetsLookupsFactory implements ExecutionTargetsLookupsFactory {

    private final ResourcesManager resourcesManager;
    private final RemoteAccessManager remoteAccessManager;
    private final CapabilityServiceQueryService capabilityServiceQueryService;

    public ResourceManagementExecutionTargetsLookupsFactory(ResourcesManager resourcesManager,
                                                             RemoteAccessManager remoteAccessManager,
                                                             CapabilityServiceQueryService capabilityServiceQueryService) {
        this.resourcesManager = resourcesManager;
        this.remoteAccessManager = remoteAccessManager;
        this.capabilityServiceQueryService = capabilityServiceQueryService;
    }

    @Override
    public ExecutionTargetsResolver.Lookups create(JwtAuthenticationToken jwtAuthenticationToken) {
        var userContext = UserContext.fromJwt(jwtAuthenticationToken);
        return new ResourceManagementExecutionTargetsLookups(resourcesManager, remoteAccessManager,
                capabilityServiceQueryService, userContext, jwtAuthenticationToken);
    }
}
