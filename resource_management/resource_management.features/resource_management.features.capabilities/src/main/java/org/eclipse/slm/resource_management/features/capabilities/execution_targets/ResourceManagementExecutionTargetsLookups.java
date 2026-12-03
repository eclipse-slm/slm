package org.eclipse.slm.resource_management.features.capabilities.execution_targets;

import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.resource_management.common.execution_targets.ExecutionTargetsResolver;
import org.eclipse.slm.resource_management.common.execution_targets.ResourceAddress;
import org.eclipse.slm.resource_management.common.execution_targets.ServiceInstance;
import org.eclipse.slm.resource_management.common.remote_access.RemoteAccessDTOReadMinimal;
import org.eclipse.slm.resource_management.common.remote_access.RemoteAccessManager;
import org.eclipse.slm.resource_management.common.resources.ResourcesManager;
import org.eclipse.slm.resource_management.features.capabilities.clusters.MultiHostCapabilityService;
import org.eclipse.slm.resource_management.features.capabilities.persistence.CapabilityServiceQueryService;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.List;
import java.util.Optional;

/**
 * DB-backed {@link ExecutionTargetsResolver.Lookups}: resource addresses and remote accesses are resolved with the
 * caller's own access rights (via {@link ResourcesManager} / {@link RemoteAccessManager}); capability service
 * instances are matched by their computed service name among the services of resources the caller can access.
 */
class ResourceManagementExecutionTargetsLookups implements ExecutionTargetsResolver.Lookups {

    private final ResourcesManager resourcesManager;
    private final RemoteAccessManager remoteAccessManager;
    private final CapabilityServiceQueryService capabilityServiceQueryService;
    private final UserContext userContext;
    private final JwtAuthenticationToken jwtAuthenticationToken;

    ResourceManagementExecutionTargetsLookups(ResourcesManager resourcesManager, RemoteAccessManager remoteAccessManager,
                                              CapabilityServiceQueryService capabilityServiceQueryService,
                                              UserContext userContext, JwtAuthenticationToken jwtAuthenticationToken) {
        this.resourcesManager = resourcesManager;
        this.remoteAccessManager = remoteAccessManager;
        this.capabilityServiceQueryService = capabilityServiceQueryService;
        this.userContext = userContext;
        this.jwtAuthenticationToken = jwtAuthenticationToken;
    }

    @Override
    public Optional<ResourceAddress> resourceAddress(java.util.UUID resourceId) {
        return this.resourcesManager.getResourceById(resourceId, this.userContext)
                .map(resource -> new ResourceAddress(resource.getIp(), resource.getHostname()));
    }

    @Override
    public List<RemoteAccessDTOReadMinimal> remoteAccesses(java.util.UUID nodeId) {
        return this.remoteAccessManager.getRemoteAccessesOfResource(nodeId, this.jwtAuthenticationToken);
    }

    @Override
    public List<ServiceInstance> serviceInstances(String serviceName) {
        return this.capabilityServiceQueryService.getCapabilityServices().stream()
                .filter(service -> serviceName.equals(service.getServiceName()))
                // Only capability services on a resource the caller can access are returned.
                .filter(service -> service instanceof MultiHostCapabilityService
                        || this.resourcesManager.getResourceById(service.getResourceId(), this.userContext).isPresent())
                .map(this::toInstance)
                .toList();
    }

    private ServiceInstance toInstance(org.eclipse.slm.resource_management.features.capabilities.model.CapabilityService service) {
        if (service instanceof MultiHostCapabilityService) {
            // Dummy cluster instance, no real host: never dereferenced by the selector once cluster=true is seen.
            return new ServiceInstance(service.getServiceId(), null, null, service.getPort(),
                    service.getTags(), service.getMeta(), true);
        }
        var address = this.resourcesManager.getResourceById(service.getResourceId(), this.userContext)
                .map(resource -> resource.getIp() != null && !resource.getIp().isBlank() ? resource.getIp() : resource.getHostname())
                .orElse(null);
        return new ServiceInstance(service.getServiceId(), service.getResourceId(), address, service.getPort(),
                service.getTags(), service.getMeta(), false);
    }
}
