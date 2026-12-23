package org.eclipse.slm.resource_management.features.cluster_capabilities;

import org.eclipse.slm.resource_management.features.production_windows.jobs.JobSubject;
import org.eclipse.slm.resource_management.features.cluster_capabilities.handler.GatedClusterJobHandler;
import org.eclipse.slm.resource_management.features.production_windows.jobs.ResourceJobGate;
import org.eclipse.slm.resource_management.features.production_windows.jobs.GatedResourceJobsRestController;
import org.eclipse.slm.resource_management.features.production_windows.jobs.GatedResourceJob;

import org.eclipse.slm.common.access.AccessControlService;
import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.resource_management.common.access.AccessControlObjectType;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.eclipse.slm.resource_management.common.exceptions.ResourceNotFoundException;
import org.eclipse.slm.resource_management.features.capabilities.dto.CapabilityDTOApi;
import org.eclipse.slm.resource_management.features.capabilities.model.Capability;
import org.eclipse.slm.resource_management.features.capabilities.model.CapabilityMapper;
import org.eclipse.slm.resource_management.features.capabilities.persistence.CapabilityJpaRepository;
import org.eclipse.slm.resource_management.features.cluster_capabilities.model.Cluster;
import org.eclipse.slm.common.utils.keycloak.KeycloakTokenUtil;
import org.eclipse.slm.resource_management.common.access.OwnerGroupCheck;
import org.eclipse.slm.resource_management.features.cluster_capabilities.model.ClusterCreateRequest;
import org.eclipse.slm.resource_management.features.cluster_capabilities.handler.ClusterHandler;
import io.swagger.v3.oas.annotations.Operation;
import org.eclipse.slm.common.restserver.annotations.AuthorizedAsSlmUser;
import org.eclipse.slm.resource_management.common.jobguard.ResourceJobGuard;
import org.eclipse.slm.resource_management.common.jobguard.ResourceJobKind;
import org.eclipse.slm.resource_management.common.jobguard.ResourceOperation;
import org.apache.commons.lang3.NotImplementedException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.*;

import java.util.*;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/resources/clusters")
@Tag(name = "Clusters")
public class ClustersRestController {
    private final static Logger LOG = LoggerFactory.getLogger(ClustersRestController.class);

    private final ClusterHandler clusterHandler;

    private final CapabilityJpaRepository capabilityJpaRepository;

    private final AccessControlService accessControlService;

    private final ResourceJobGuard resourceJobGuard;

    private final ResourceJobGate resourceJobGate;

    @Autowired
    public ClustersRestController(
            ClusterHandler clusterHandler, CapabilityJpaRepository capabilityJpaRepository,
            AccessControlService accessControlService, ResourceJobGuard resourceJobGuard,
            ResourceJobGate resourceJobGate
    ) {
        this.clusterHandler = clusterHandler;
        this.capabilityJpaRepository = capabilityJpaRepository;
        this.accessControlService = accessControlService;
        this.resourceJobGuard = resourceJobGuard;
        this.resourceJobGate = resourceJobGate;
    }

    /** The cluster itself (its resource id is its own id) and its current members. */
    private List<UUID> clusterAndMembers(UUID clusterServiceId) {
        var resourceIds = new ArrayList<UUID>();
        resourceIds.add(clusterServiceId);
        resourceIds.addAll(this.clusterHandler.getClusterMembers(clusterServiceId));
        return resourceIds;
    }

    private static JwtAuthenticationToken currentJwt() {
        return (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
    }

    private List<UUID> withResource(List<UUID> resourceIds, UUID resourceId) {
        var all = new ArrayList<>(resourceIds);
        all.add(resourceId);
        return all;
    }

    /** Inaccessible clusters are reported like missing ones, so their ids are not confirmed. */
    private void checkClusterAccess(UUID clusterServiceId, JwtAuthenticationToken jwtAuthenticationToken) {
        if (!this.accessControlService.hasAccess(AccessControlObjectType.CAPABILITY_SERVICE, clusterServiceId,
                UserContext.fromJwt(jwtAuthenticationToken))) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Cluster '" + clusterServiceId + "' not found");
        }
    }

    /** Only resources the caller has access to may become members of a cluster. */
    private void checkResourceAccess(UUID resourceId, JwtAuthenticationToken jwtAuthenticationToken)
            throws ResourceNotFoundException {
        if (!this.accessControlService.hasAccess(AccessControlObjectType.RESOURCE, resourceId,
                UserContext.fromJwt(jwtAuthenticationToken))) {
            throw new ResourceNotFoundException(resourceId);
        }
    }

    /** The new cluster as the approvers see it: its type and the roles of the members. */
    private JobSubject subjectOf(ClusterCreateRequest request) {
        var type = this.capabilityJpaRepository.findById(request.getClusterTypeId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "Cluster type '" + request.getClusterTypeId() + "' not found"));
        var members = request.getClusterMembers() == null ? Map.<UUID, String>of() : request.getClusterMembers();
        return JobSubject.of("New " + type.getName() + " cluster: " + members.entrySet().stream()
                .map(member -> member.getKey() + " as " + member.getValue()).sorted()
                .collect(Collectors.joining(", ")), request.getClusterTypeId().toString());
    }

    private JobSubject subjectOf(UUID clusterServiceId, String change) {
        var name = this.clusterHandler.getClusters(UserContext.fromJwt(currentJwt())).stream()
                .filter(cluster -> clusterServiceId.equals(cluster.getId())).map(Cluster::getName)
                .filter(Objects::nonNull).findFirst().orElse(clusterServiceId.toString());
        return JobSubject.of("Cluster " + name + (change == null ? "" : ": " + change), clusterServiceId.toString());
    }

    @RequestMapping(value = "/types", method = RequestMethod.GET)
    @Operation(summary = "Get all available cluster types")
    public ResponseEntity<List<CapabilityDTOApi>> getClusterTypes() {
        List<Capability> capabilityList = capabilityJpaRepository.findAll();

        capabilityList = capabilityList
                .stream()
                .filter(c -> !c.getClusterMemberTypes().isEmpty())
                .toList();

        List<CapabilityDTOApi> capabilityDTOApiList = capabilityList
                .stream()
                .map(CapabilityMapper.INSTANCE::toDto)
                .collect(Collectors.toList());

        return ResponseEntity.ok(capabilityDTOApiList);
    }

    @RequestMapping(value = "", method = RequestMethod.GET)
    @Operation(summary = "Get all cluster resources of user")
    public @ResponseBody
    List<Cluster> getClusterResources() throws NotImplementedException {
        return clusterHandler.getClusters(UserContext.fromJwt(currentJwt()));
    }

    @RequestMapping(value = "", method = RequestMethod.POST)
    @AuthorizedAsSlmUser // the guard checks who may start or request the job
    @Operation(summary = "Create a cluster")
    public ResponseEntity<GatedResourceJob> createClusterResource(@RequestBody ClusterCreateRequest clusterCreateRequest)
            throws ResourceNotFoundException {
        var jwtAuthenticationToken = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
        // The UI sends no owner group for clusters: without this default the cluster's policy got an empty subject
        if (clusterCreateRequest.getFullPathOwnerGroupId() == null || clusterCreateRequest.getFullPathOwnerGroupId().isBlank()) {
            clusterCreateRequest.setFullPathOwnerGroupId("/users/" + KeycloakTokenUtil.getUserUuid(jwtAuthenticationToken));
        }
        OwnerGroupCheck.checkOwnerGroup(jwtAuthenticationToken, clusterCreateRequest.getFullPathOwnerGroupId());
        if (clusterCreateRequest.getClusterMembers() != null) {
            for (var memberResourceId : clusterCreateRequest.getClusterMembers().keySet()) {
                this.checkResourceAccess(memberResourceId, jwtAuthenticationToken);
            }
        }
        var operation = ResourceOperation.of(ResourceJobKind.CLUSTER_CREATE,
                clusterCreateRequest.getClusterMembers() == null ? List.of()
                        : clusterCreateRequest.getClusterMembers().keySet());
        if (clusterCreateRequest.getSkipInstall()) { // no job runs on the members
            this.resourceJobGuard.check(operation);
        } else {
            var gated = this.resourceJobGate.gate(operation, this.resourceJobGuard.needsApproval(operation),
                    () -> this.subjectOf(clusterCreateRequest),
                    GatedClusterJobHandler.Request.create(clusterCreateRequest), jwtAuthenticationToken);
            if (gated.isPresent()) {
                return GatedResourceJobsRestController.accepted(gated.get());
            }
        }

        clusterHandler.create(clusterCreateRequest, jwtAuthenticationToken);
        return ResponseEntity.ok().build();
    }

    @RequestMapping(value = "/{clusterUuid}", method = RequestMethod.DELETE)
    @AuthorizedAsSlmUser // the guard checks who may start or request the job
    @Operation(summary = "Delete cluster resource",
            description = "Uninstalls the cluster on its members and then removes it. With force=true a FAILED "
                    + "cluster is removed from SLM right away, without the uninstall job (e.g. if its members are "
                    + "unreachable); what the cluster installed on reachable members stays there.")
    public ResponseEntity<GatedResourceJob> deleteClusterResource(
            @PathVariable(name = "clusterUuid") UUID clusterServiceId,
            @RequestParam(name = "force", required = false, defaultValue = "false") boolean force
    ) {
        var jwtAuthenticationToken = currentJwt();
        this.checkClusterAccess(clusterServiceId, jwtAuthenticationToken);
        var operation = ResourceOperation.of(ResourceJobKind.CLUSTER_DELETE, this.clusterAndMembers(clusterServiceId));
        if (force) { // no job runs on the members, so their production windows do not matter
            this.resourceJobGuard.check(operation);
            clusterHandler.forceDelete(jwtAuthenticationToken, clusterServiceId);
            return ResponseEntity.ok().build();
        }
        var gated = this.resourceJobGate.gate(operation, this.resourceJobGuard.needsApproval(operation),
                () -> this.subjectOf(clusterServiceId, null), GatedClusterJobHandler.Request.delete(clusterServiceId), jwtAuthenticationToken);
        if (gated.isPresent()) {
            return GatedResourceJobsRestController.accepted(gated.get());
        }
        clusterHandler.delete(
                jwtAuthenticationToken,
                clusterServiceId
        );
        return ResponseEntity.ok().build();
    }

    @RequestMapping(value = "/{clusterServiceId}/members", method = RequestMethod.GET)
    @Operation(summary = "Get members of cluster")
    public List<UUID> getClusterMembers(
            @PathVariable(name = "clusterServiceId") UUID clusterServiceId
    ) {
        this.checkClusterAccess(clusterServiceId, currentJwt());

        return this.clusterHandler.getClusterMembers(clusterServiceId);
    }

    @RequestMapping(value = "/{clusterUuid}/members", method = RequestMethod.POST)
    @AuthorizedAsSlmUser // the guard checks who may start or request the job
    @Operation(summary = "Add new Member to cluster")
    public ResponseEntity<GatedResourceJob> addClusterMember(
            @PathVariable(name = "clusterUuid") UUID clusterServiceId,
            @RequestParam(name = "resourceId") UUID resourceId
    ) throws ResourceNotFoundException {
        var jwtAuthenticationToken = currentJwt();
        this.checkClusterAccess(clusterServiceId, jwtAuthenticationToken);
        this.checkResourceAccess(resourceId, jwtAuthenticationToken);
        var operation = ResourceOperation.of(ResourceJobKind.CLUSTER_SCALE,
                this.withResource(this.clusterAndMembers(clusterServiceId), resourceId));
        var gated = this.resourceJobGate.gate(operation, this.resourceJobGuard.needsApproval(operation),
                () -> this.subjectOf(clusterServiceId, "add " + resourceId), GatedClusterJobHandler.Request.add(clusterServiceId, resourceId), jwtAuthenticationToken);
        if (gated.isPresent()) {
            return GatedResourceJobsRestController.accepted(gated.get());
        }
        clusterHandler.scaleUp(
                jwtAuthenticationToken,
                clusterServiceId,
                resourceId
        );
        return ResponseEntity.ok().build();
    }


    @RequestMapping(value = "/{clusterUuid}/members", method = RequestMethod.DELETE)
    @AuthorizedAsSlmUser // the guard checks who may start or request the job
    @Operation(summary = "Remove member of cluster")
    public ResponseEntity<GatedResourceJob> removeClusterMember(
            @PathVariable(name = "clusterUuid") UUID clusterServiceId,
            @RequestParam(name = "resourceId") UUID resourceId
    ) throws ResourceNotFoundException {
        var jwtAuthenticationToken = currentJwt();
        this.checkClusterAccess(clusterServiceId, jwtAuthenticationToken);
        var operation = ResourceOperation.of(ResourceJobKind.CLUSTER_SCALE,
                this.withResource(this.clusterAndMembers(clusterServiceId), resourceId));
        var gated = this.resourceJobGate.gate(operation, this.resourceJobGuard.needsApproval(operation),
                () -> this.subjectOf(clusterServiceId, "remove " + resourceId), GatedClusterJobHandler.Request.remove(clusterServiceId, resourceId), jwtAuthenticationToken);
        if (gated.isPresent()) {
            return GatedResourceJobsRestController.accepted(gated.get());
        }
        clusterHandler.scaleDown(
                jwtAuthenticationToken,
                clusterServiceId,
                resourceId
        );
        return ResponseEntity.ok().build();
    }
}
