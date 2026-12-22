package org.eclipse.slm.resource_management.features.cluster_capabilities.handler;

import org.eclipse.slm.resource_management.common.jobguard.DelayedJobToken;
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

    private final ClusterHandler clusterHandler;
    private final ResourceJobGate gate;

    public GatedClusterJobHandler(ClusterHandler clusterHandler, ResourceJobGate gate) {
        this.clusterHandler = clusterHandler;
        this.gate = gate;
    }

    @Override
    public Set<ResourceJobKind> kinds() {
        return Set.of(ResourceJobKind.CLUSTER_CREATE, ResourceJobKind.CLUSTER_SCALE, ResourceJobKind.CLUSTER_DELETE);
    }

    @Override
    public void start(GatedResourceJob job, DelayedJobToken token) throws Exception {
        var request = this.gate.payloadOf(job, Request.class);
        if (job.getKind() == ResourceJobKind.CLUSTER_CREATE) {
            this.clusterHandler.create(request.create(), token);
            return;
        }
        this.checkMembersUnchanged(job, request);
        if (job.getKind() == ResourceJobKind.CLUSTER_DELETE) {
            this.clusterHandler.delete(token, request.clusterId());
        } else if (request.add() != null) {
            this.clusterHandler.scaleUp(token, request.clusterId(), request.add());
        } else {
            this.clusterHandler.scaleDown(token, request.clusterId(), request.remove());
        }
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
