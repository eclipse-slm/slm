package org.eclipse.slm.resource_management.common.execution_targets;

import org.eclipse.slm.common.consul.client.ConsulClient;
import org.eclipse.slm.common.consul.model.catalog.Service;
import org.eclipse.slm.resource_management.common.adapters.RemoteAccessConsulClient;
import org.eclipse.slm.resource_management.common.adapters.ResourcesConsulClient;
import org.eclipse.slm.resource_management.common.remote_access.RemoteAccessDTOReadMinimal;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Consul implementation of {@link ExecutionTargetsResolver.Lookups}. Replace when resources move to the RM database. */
final class ConsulExecutionTargetsLookups implements ExecutionTargetsResolver.Lookups {

    /** Node meta written by ClusterCreateFunctions for the dummy node representing a multi-host cluster. */
    static final String NODE_META_RESOURCE_TYPE = "resource_type";
    static final String RESOURCE_TYPE_CLUSTER = "cluster";

    private final ConsulClient consulClient;
    private final ResourcesConsulClient resourcesClient;
    private final RemoteAccessConsulClient remoteAccessClient;

    private ConsulExecutionTargetsLookups(ConsulClient consulClient) {
        this.consulClient = consulClient;
        this.resourcesClient = new ResourcesConsulClient(consulClient);
        this.remoteAccessClient = new RemoteAccessConsulClient(consulClient);
    }

    static ExecutionTargetsResolver.Lookups from(ConsulClient consulClient) {
        return new ConsulExecutionTargetsLookups(consulClient);
    }

    @Override
    public Optional<ResourceAddress> resourceAddress(UUID resourceId) {
        return this.resourcesClient.getResourceById(resourceId)
                .map(r -> new ResourceAddress(r.getIp(), r.getHostname()));
    }

    @Override
    public List<RemoteAccessDTOReadMinimal> remoteAccesses(UUID nodeId) {
        return this.remoteAccessClient.getRemoteAccesses(nodeId);
    }

    @Override
    public List<ServiceInstance> serviceInstances(String serviceName) {
        return this.consulClient.services().getServiceByName(serviceName).orElse(List.of()).stream()
                .map(ConsulExecutionTargetsLookups::toInstance)
                .toList();
    }

    static ServiceInstance toInstance(Service service) {
        var address = service.getServiceAddress() != null && !service.getServiceAddress().isBlank()
                ? service.getServiceAddress() : service.getAddress();
        var nodeMeta = service.getNodeMeta() == null ? Map.<String, String>of() : service.getNodeMeta();
        var cluster = RESOURCE_TYPE_CLUSTER.equals(nodeMeta.get(NODE_META_RESOURCE_TYPE));
        return new ServiceInstance(service.getServiceId(), service.getNodeId(), address, service.getServicePort(),
                service.getServiceTags(), service.getServiceMeta(), cluster);
    }
}
