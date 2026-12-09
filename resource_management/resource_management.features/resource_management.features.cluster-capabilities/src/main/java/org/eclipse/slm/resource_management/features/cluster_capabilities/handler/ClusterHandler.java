package org.eclipse.slm.resource_management.features.cluster_capabilities.handler;


import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.resource_management.common.exceptions.ResourceNotFoundException;
import org.eclipse.slm.resource_management.features.capabilities.model.ClusterCapabilityService;
import org.eclipse.slm.resource_management.features.cluster_capabilities.model.Cluster;
import org.eclipse.slm.resource_management.features.cluster_capabilities.model.ClusterCreateRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

@Component
public class ClusterHandler {

    private final static Logger LOG = LoggerFactory.getLogger(ClusterHandler.class);

    private final ClusterCreateFunctions clusterCreateFunctions;

    private final ClusterDeleteFunctions clusterDeleteFunctions;

    private final ClusterScaleFunctions clusterScaleFunctions;

    private  final ClusterGetFunctions clusterGetFunctions;

    public ClusterHandler(ClusterCreateFunctions clusterCreateFunctions, ClusterDeleteFunctions clusterDeleteFunctions, ClusterScaleFunctions clusterScaleFunctions, ClusterGetFunctions clusterGetFunctions) {
        this.clusterCreateFunctions = clusterCreateFunctions;
        this.clusterDeleteFunctions = clusterDeleteFunctions;
        this.clusterScaleFunctions = clusterScaleFunctions;
        this.clusterGetFunctions = clusterGetFunctions;
    }

    public List<Cluster> getClusters(UserContext userContext) {
        return this.clusterGetFunctions.getClusters(userContext);
    }

    public List<UUID> getClusterMembers(UUID clusterServiceId) {
        return this.clusterGetFunctions.getClusterMembers(clusterServiceId);
    }

    public ClusterJob create(
            ClusterCapabilityService clusterCapabilityService,
            JwtAuthenticationToken jwtAuthenticationToken,
            ClusterCreateRequest clusterCreateRequest
    ) {
        return this.clusterCreateFunctions.create(clusterCapabilityService, jwtAuthenticationToken, clusterCreateRequest);
    }

    public void delete(
            JwtAuthenticationToken jwtAuthenticationToken,
            UUID clusterServiceId
    ) {
        this.clusterDeleteFunctions.delete(jwtAuthenticationToken, clusterServiceId);
    }

    /** See {@link ClusterDeleteFunctions#forceDelete}. */
    public void forceDelete(
            JwtAuthenticationToken jwtAuthenticationToken,
            UUID clusterServiceId
    ) {
        this.clusterDeleteFunctions.forceDelete(jwtAuthenticationToken, clusterServiceId);
    }

    public UUID scaleUp(
            JwtAuthenticationToken jwtAuthenticationToken,
            UUID clusterServiceId,
            UUID resourceId
    ) throws ResourceNotFoundException {
        return this.clusterScaleFunctions.scaleUp(jwtAuthenticationToken, clusterServiceId, resourceId);
    }

    public UUID scaleDown(
            JwtAuthenticationToken jwtAuthenticationToken,
            UUID clusterServiceId,
            UUID resourceId
    ) throws ResourceNotFoundException {
        return this.clusterScaleFunctions.scaleDown(jwtAuthenticationToken, clusterServiceId, resourceId);
    }
}
