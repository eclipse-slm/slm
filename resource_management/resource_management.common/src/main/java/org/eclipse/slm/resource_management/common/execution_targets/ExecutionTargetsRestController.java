package org.eclipse.slm.resource_management.common.execution_targets;

import io.swagger.v3.oas.annotations.tags.Tag;
import org.eclipse.slm.common.consul.client.ConsulClient;
import org.eclipse.slm.common.consul.client.ConsulClientFactory;
import org.eclipse.slm.common.consul.client.auth.ConsulJwtAuthentication;
import org.eclipse.slm.common.consul.model.catalog.Service;
import org.eclipse.slm.resource_management.common.adapters.RemoteAccessConsulClient;
import org.eclipse.slm.resource_management.common.adapters.RemoteAccessConsulClientFactory;
import org.eclipse.slm.resource_management.common.adapters.ResourcesConsulClient;
import org.eclipse.slm.resource_management.common.adapters.ResourcesConsulClientFactory;
import org.eclipse.slm.resource_management.common.remote_access.RemoteAccessDTOReadMinimal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.*;

@RestController
@RequestMapping(ExecutionTargetsRestApiConfig.BASE_PATH)
@Tag(name = ExecutionTargetsRestApiConfig.TAG)
public class ExecutionTargetsRestController implements ExecutionTargetsRestApi {

    private static final Logger LOG = LoggerFactory.getLogger(ExecutionTargetsRestController.class);

    private final ResourcesConsulClientFactory resourcesConsulClientFactory;
    private final RemoteAccessConsulClientFactory remoteAccessConsulClientFactory;
    private final ConsulClientFactory consulClientFactory;
    private final ExecutionTargetsResolver resolver = new ExecutionTargetsResolver();

    public ExecutionTargetsRestController(ResourcesConsulClientFactory resourcesConsulClientFactory,
                                          RemoteAccessConsulClientFactory remoteAccessConsulClientFactory,
                                          ConsulClientFactory consulClientFactory) {
        this.resourcesConsulClientFactory = resourcesConsulClientFactory;
        this.remoteAccessConsulClientFactory = remoteAccessConsulClientFactory;
        this.consulClientFactory = consulClientFactory;
    }

    @Override
    public ResponseEntity<ExecutionTargetsDTO> resolveExecutionTargets(ExecutionTargetsRequestDTO request) {
        var jwt = ((JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication()).getToken().getTokenValue();
        return ResponseEntity.ok(this.resolver.resolve(request, consulLookups(jwt)));
    }

    @ExceptionHandler(ExecutionTargetsResolver.TargetNotFoundException.class)
    public ResponseEntity<String> handleNotFound(ExecutionTargetsResolver.TargetNotFoundException e) {
        return ResponseEntity.status(404).body(e.getMessage());
    }

    private ExecutionTargetsResolver.Lookups consulLookups(String jwt) {
        return consulLookups(this.resourcesConsulClientFactory.create(jwt),
                this.remoteAccessConsulClientFactory.create(jwt),
                this.consulClientFactory.create(new ConsulJwtAuthentication(this.consulClientFactory.getConsulUrl(), jwt)));
    }

    /** Consul-backed lookups. Replace this method when resources move to the RM database. */
    static ExecutionTargetsResolver.Lookups consulLookups(ResourcesConsulClient resourcesClient,
                                                          RemoteAccessConsulClient remoteAccessClient,
                                                          ConsulClient consulClient) {
        return new ExecutionTargetsResolver.Lookups() {
            @Override
            public Optional<String> resourceAddress(UUID resourceId) {
                return resourcesClient.getResourceById(resourceId)
                        .map(r -> r.getIp() != null ? r.getIp() : r.getHostname());
            }

            @Override
            public List<RemoteAccessDTOReadMinimal> remoteAccesses(UUID nodeId) {
                return remoteAccessClient.getRemoteAccesses(nodeId);
            }

            @Override
            public List<ServiceInstance> serviceInstances(String serviceName) {
                return consulClient.services().getServiceByName(serviceName).orElse(List.of()).stream()
                        .map(ExecutionTargetsRestController::toInstance)
                        .toList();
            }
        };
    }

    private static ServiceInstance toInstance(Service service) {
        var address = service.getServiceAddress() != null && !service.getServiceAddress().isBlank()
                ? service.getServiceAddress() : service.getAddress();
        return new ServiceInstance(service.getServiceId(), service.getNodeId(), address, service.getServicePort(),
                service.getServiceTags(), service.getServiceMeta());
    }
}
