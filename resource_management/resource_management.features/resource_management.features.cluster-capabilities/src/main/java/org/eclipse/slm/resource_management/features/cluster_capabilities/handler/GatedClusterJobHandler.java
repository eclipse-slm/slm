package org.eclipse.slm.resource_management.features.cluster_capabilities.handler;

import org.eclipse.slm.resource_management.common.change_plans.ResourceChangePlanStatus;
import org.eclipse.slm.resource_management.common.jobguard.DelayedJobToken;
import org.eclipse.slm.resource_management.features.capabilities.model.CapabilityServiceStatus;
import org.eclipse.slm.resource_management.features.capabilities.model.ClusterCapabilityService;
import org.eclipse.slm.resource_management.features.capabilities.persistence.ClusterCapabilityServicePersistence;
import org.eclipse.slm.resource_management.common.jobguard.ResourceJobKind;
import org.eclipse.slm.resource_management.features.cluster_capabilities.model.ClusterCreateRequest;
import org.eclipse.slm.resource_management.features.production_windows.jobs.GatedResourceJob;
import org.eclipse.slm.resource_management.features.production_windows.jobs.GatedResourceJobHandler;
import org.eclipse.slm.resource_management.features.production_windows.jobs.ResourceJobGate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** Creates, scales and deletes clusters whose job waited for the production windows of the cluster and its members. */
@Component
public class GatedClusterJobHandler implements GatedResourceJobHandler {

    /** What to do with the cluster: exactly one of {@code create}, {@code add}, {@code remove}, or none to delete it. */
    public record Request(UUID clusterId, ClusterCreateRequest create, UUID add, UUID remove) {

        public static Request create(ClusterCreateRequest request) {
            return new Request(null, request, null, null);
        }

        public static Request delete(UUID clusterId) {
            return new Request(clusterId, null, null, null);
        }

        public static Request add(UUID clusterId, UUID resourceId) {
            return new Request(clusterId, null, resourceId, null);
        }

        public static Request remove(UUID clusterId, UUID resourceId) {
            return new Request(clusterId, null, null, resourceId);
        }
    }

    private static final int UUID_LENGTH = 36;
    private static final String ADDED = "+";
    private static final String REMOVED = "-";

    private final ClusterHandler clusterHandler;
    private final ClusterJobRegistry clusterJobRegistry;
    private final ClusterCapabilityServicePersistence clusters;
    private final ResourceJobGate gate;

    public GatedClusterJobHandler(ClusterHandler clusterHandler, ClusterJobRegistry clusterJobRegistry,
                                  ClusterCapabilityServicePersistence clusters, ResourceJobGate gate) {
        this.clusterJobRegistry = clusterJobRegistry;
        this.clusters = clusters;
        this.clusterHandler = clusterHandler;
        this.gate = gate;
    }

    @Override
    public Set<ResourceJobKind> kinds() {
        return Set.of(ResourceJobKind.CLUSTER_CREATE, ResourceJobKind.CLUSTER_SCALE, ResourceJobKind.CLUSTER_DELETE);
    }

    @Override
    public String start(GatedResourceJob job, DelayedJobToken token) throws Exception {
        var request = this.gate.payloadOf(job, Request.class);
        if (job.getKind() == ResourceJobKind.CLUSTER_CREATE) {
            return this.clusterHandler.create(request.create(), token).getClusterServiceId();
        }
        this.checkMembersUnchanged(job, request);
        if (job.getKind() == ResourceJobKind.CLUSTER_DELETE) {
            this.clusterHandler.delete(token, request.clusterId());
        } else if (request.add() != null) {
            this.clusterHandler.scaleUp(token, request.clusterId(), request.add());
        } else {
            this.clusterHandler.scaleDown(token, request.clusterId(), request.remove());
        }
        if (job.getKind() == ResourceJobKind.CLUSTER_DELETE) {
            return request.clusterId().toString();
        }
        return request.clusterId() + (request.add() != null ? ADDED + request.add() : REMOVED + request.remove());
    }

    /** Read from the cluster, because the operations are only kept in memory: it changes only if they succeed. */
    @Override
    public ResourceChangePlanStatus result(GatedResourceJob job) {
        var clusterId = job.getReference().substring(0, UUID_LENGTH);
        // before the cluster is read: the operation may end in between
        var unfinished = this.clusterJobRegistry.isUnfinished(clusterId, switch (job.getKind()) {
            case CLUSTER_CREATE -> ClusterJob.CORRELATION_TYPE_CREATE;
            case CLUSTER_DELETE -> ClusterJob.CORRELATION_TYPE_DELETE;
            default -> ClusterJob.CORRELATION_TYPE_SCALE;
        });
        if (unfinished) {
            return ResourceChangePlanStatus.running(job.getKind() + " runs");
        }
        var cluster = this.clusters.getById(UUID.fromString(clusterId));
        var succeeded = switch (job.getKind()) {
            case CLUSTER_CREATE -> cluster.isPresent() && cluster.get().getStatus() == CapabilityServiceStatus.READY;
            case CLUSTER_DELETE -> cluster.isEmpty();
            default -> cluster.isPresent() && this.isScaled(job.getReference().substring(UUID_LENGTH), cluster.get());
        };
        return succeeded ? ResourceChangePlanStatus.succeeded()
                : ResourceChangePlanStatus.failed(job.getKind() + " failed, see the log of its job");
    }

    private boolean isScaled(String change, ClusterCapabilityService cluster) {
        var members = cluster.getMemberMapping() == null ? Set.<UUID>of() : cluster.getMemberMapping().keySet();
        return change.startsWith(ADDED) == members.contains(UUID.fromString(change.substring(1)));
    }

    /** Only the windows and rights of the members at the time of the request were checked. */
    private void checkMembersUnchanged(GatedResourceJob job, Request request) {
        var members = this.clusterHandler.getClusterMembers(request.clusterId());
        if (!new HashSet<>(job.getResourceIds()).containsAll(members)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Members were added to cluster '"
                    + request.clusterId() + "' while the job waited; request it again");
        }
    }
}
