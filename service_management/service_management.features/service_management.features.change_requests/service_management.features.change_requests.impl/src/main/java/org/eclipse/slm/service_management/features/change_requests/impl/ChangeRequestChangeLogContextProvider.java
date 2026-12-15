package org.eclipse.slm.service_management.features.change_requests.impl;

import org.eclipse.slm.service_management.features.change_requests.api.ApproverType;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequest;
import org.eclipse.slm.service_management.features.change_requests.api.RequesterType;
import org.eclipse.slm.service_management.features.service_deployment.api.provenance.ChangeLogActor;
import org.eclipse.slm.service_management.features.service_deployment.api.provenance.ChangeLogActorType;
import org.eclipse.slm.service_management.features.service_deployment.api.provenance.ChangeLogApproval;
import org.eclipse.slm.service_management.features.service_deployment.api.provenance.ChangeLogContextProvider;
import org.eclipse.slm.service_management.features.service_deployment.api.provenance.ChangeLogEntry;
import org.eclipse.slm.service_management.features.service_deployment.api.provenance.ChangeLogEvidence;
import org.eclipse.slm.service_management.features.service_deployment.api.provenance.ChangeLogModel;
import org.eclipse.slm.service_management.features.service_deployment.api.provenance.ChangeLogPolicy;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.UUID;

/**
 * Supplies the change log entry written at the end of a job with the context of the change request that started it:
 * requester, trigger, model, diff, evidence, approvals and the approving policy.
 */
@Component
public class ChangeRequestChangeLogContextProvider implements ChangeLogContextProvider {

    private final ChangeRequestService changeRequestService;

    public ChangeRequestChangeLogContextProvider(ChangeRequestService changeRequestService) {
        this.changeRequestService = changeRequestService;
    }

    @Override
    public ChangeLogEntry contextForJob(String jobId) {
        return this.changeRequestService.findByJobId(jobId).map(ChangeRequestChangeLogContextProvider::toEntry)
                .orElse(null);
    }

    static ChangeLogEntry toEntry(ChangeRequest cr) {
        var requester = cr.requester();
        var actor = requester == null || requester.subject() == null ? null : new ChangeLogActor(
                requester.type() == RequesterType.AGENT ? ChangeLogActorType.AGENT : ChangeLogActorType.HUMAN,
                requester.subject(),
                cr.requestedVia() == null ? null : cr.requestedVia().channel());
        var model = cr.model() == null || cr.model().name() == null ? null
                : new ChangeLogModel(cr.model().name(), cr.model().version(), cr.model().hash());
        var evidence = cr.evidence().stream()
                .map(e -> new ChangeLogEvidence(e.type(), e.status() == null ? null : e.status().name(), e.ref(),
                        e.summary()))
                .toList();
        var approvals = cr.approvals().stream()
                .map(a -> new ChangeLogApproval(a.approverType() == ApproverType.POLICY ? ChangeLogActorType.POLICY
                        : ChangeLogActorType.HUMAN, a.approverRef(), a.decidedAt(), a.decision().name()))
                .toList();
        var policy = cr.approvals().stream()
                .filter(a -> a.approverType() == ApproverType.POLICY && a.approverRef() != null
                        && a.approverRef().startsWith("policy:"))
                .findFirst()
                .map(a -> {
                    var ref = a.approverRef().substring("policy:".length());
                    var at = ref.lastIndexOf('@');
                    return at < 0 ? new ChangeLogPolicy(ref, null, null)
                            : new ChangeLogPolicy(ref.substring(0, at), ref.substring(at + 1), null);
                })
                .orElse(null);
        var details = new LinkedHashMap<String, String>();
        details.put("riskClass", String.valueOf(cr.riskClass()));
        details.put("changeRequestType", cr.type().name());
        if (cr.trigger() != null && cr.trigger().type() != null) {
            details.put("triggerType", cr.trigger().type());
        }
        if (cr.requestedVia() != null && cr.requestedVia().clientId() != null) {
            details.put("requestedViaClientId", cr.requestedVia().clientId());
        }
        cr.changes().forEach(c -> details.put("change." + c.key(), c.oldValue() + " -> " + c.newValue()));
        // Only the context fields are used, entryId/action/jobId/versions/timestamps are set by the change log
        return new ChangeLogEntry(UUID.randomUUID(), Instant.EPOCH, "CHANGE_REQUEST", actor,
                cr.trigger() == null ? null : cr.trigger().ref(), cr.id(), model, cr.diffRef(), evidence, approvals,
                null, policy, null, null, cr.title(), details);
    }
}
