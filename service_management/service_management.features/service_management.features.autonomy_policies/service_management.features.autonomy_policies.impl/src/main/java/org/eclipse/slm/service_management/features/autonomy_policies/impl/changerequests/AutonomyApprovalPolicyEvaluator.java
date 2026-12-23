package org.eclipse.slm.service_management.features.autonomy_policies.impl.changerequests;

import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyDecision;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyEvaluation;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicy;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicySpec;
import org.eclipse.slm.service_management.features.autonomy_policies.api.ChangeProposal;
import org.eclipse.slm.service_management.features.autonomy_policies.impl.AutonomyPolicyService;
import org.eclipse.slm.service_management.features.change_requests.api.Change;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequest;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestAction;
import org.eclipse.slm.service_management.features.change_requests.api.RecordedBy;
import org.eclipse.slm.service_management.features.change_requests.api.RequesterType;
import org.eclipse.slm.service_management.features.change_requests.api.RiskClass;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ApprovalEvaluation;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ApprovalPolicyEvaluator;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ChangeRequestActionHandler;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

/**
 * Hooks the autonomy policies into the approval of change requests. Asked before the built-in risk class rule:
 * <ul>
 *   <li>no approved policy covers the target: abstain, the risk class rule decides;</li>
 *   <li>the change is within the envelope, autonomy is on (policy and global level) and the risk class needs a single
 *   approval: approve automatically as {@code policy:<id>@<version>}, with the review deadline of the policy. A policy
 *   is approved by one person, so it never stands in for the approvals of several;</li>
 *   <li>otherwise (outside the envelope, or autonomy switched off): a person decides according to the risk class, and
 *   the reasons are shown on the change request. On a covered target the policy also restricts: only a person who
 *   submits a change of a class that approves by itself keeps that baseline.</li>
 * </ul>
 * A change request without a single target (a rollout) is evaluated against the policy of its offering, by what it
 * does to each target ({@link ChangeRequestActionHandler#perTargetChanges}): every target's change must be approved
 * on its own, the envelope must allow the action of the whole change and limit the number of targets
 * ({@code maxTargets}), and the policy alone must cover every affected target. A firmware update is evaluated against
 * the policy that lists its devices, see {@link AutonomyPolicyService#evaluateFirmwareUpdate}.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 100)
public class AutonomyApprovalPolicyEvaluator implements ApprovalPolicyEvaluator {

    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(AutonomyApprovalPolicyEvaluator.class);

    private final AutonomyPolicyService service;

    private final ObjectProvider<ChangeRequestActionHandler> actionHandlers;

    @Autowired
    public AutonomyApprovalPolicyEvaluator(AutonomyPolicyService service,
                                           ObjectProvider<ChangeRequestActionHandler> actionHandlers) {
        this.service = service;
        this.actionHandlers = actionHandlers;
    }

    /** Without action handlers: changes without a single target are never approved automatically. */
    public AutonomyApprovalPolicyEvaluator(AutonomyPolicyService service) {
        this(service, null);
    }

    @Override
    public ApprovalEvaluation evaluate(ChangeRequest changeRequest, RiskClass riskClass) {
        if (!isFirmwareUpdate(changeRequest)
                && changeRequest.targetResourceId() == null && changeRequest.targetServiceInstanceId() == null
                && changeRequest.serviceOfferingId() == null) {
            // no single target and no offering: no policy can cover it
            return ApprovalEvaluation.abstain();
        }
        try {
            return decide(changeRequest, riskClass);
        } catch (RuntimeException e) {
            // never fail the submission (the service methods do not mark the transaction rollback-only): a person decides
            LOG.error("Autonomy policy evaluation failed for change request [id='{}']", changeRequest.id(), e);
            return new ApprovalEvaluation.RequireHuman(List.of("Autonomy policy could not be evaluated"));
        }
    }

    private ApprovalEvaluation decide(ChangeRequest changeRequest, RiskClass riskClass) {
        var proposal = toProposal(changeRequest);
        var result = isFirmwareUpdate(changeRequest)
                ? service.evaluateFirmwareUpdate(proposal, perTargetProposals(changeRequest))
                : hasSingleTarget(changeRequest) ? service.evaluateForChangeRequest(proposal)
                : service.evaluateForChangeRequest(proposal, perTargetProposals(changeRequest));
        return switch (result.decision()) {
            case ABSTAIN -> ApprovalEvaluation.abstain();
            case AUTO_APPROVE -> {
                String escalation = null;
                if (riskClass.requiredApprovals() > 1) {
                    // a policy is the decision of one person: it never replaces the approvals of several
                    escalation = "Risk class " + riskClass.level() + " needs " + riskClass.requiredApprovals()
                            + " approvals, an autonomy policy replaces only one";
                } else {
                    var uncovered = uncoveredAffectedTargets(changeRequest, result.approverRef());
                    if (!uncovered.isEmpty()) {
                        // e.g. a rollout over several instances: the policy has to cover every affected target
                        escalation = "Affected targets not covered by the policy alone: " + uncovered;
                    }
                }
                if (escalation != null) {
                    if (isHuman(changeRequest)) {
                        // a person's change the policy does not approve takes the normal way, without policy reasons
                        yield ApprovalEvaluation.abstain();
                    }
                    var escalated = new AutonomyEvaluation(AutonomyDecision.REQUIRE_HUMAN, result.policyId(),
                            result.policyVersion(), result.autonomyLevel(), null, null, List.of(escalation));
                    service.recordEvaluation(proposal, escalated);
                    yield new ApprovalEvaluation.RequireHuman(escalated.reasons());
                }
                service.recordEvaluation(proposal, result);
                yield new ApprovalEvaluation.AutoApprove(result.approverRef(), result.reviewDueAt(),
                        result.contentHash() == null ? null : "Policy content hash " + result.contentHash());
            }
            case REQUIRE_HUMAN -> {
                // A person's change the policy does not approve takes the normal way of its risk class (also a class
                // that approves by itself), without policy reasons. For everybody else (agents, service accounts) the
                // policy decides on a covered target, also when it is switched off.
                if (isHuman(changeRequest)) {
                    yield ApprovalEvaluation.abstain();
                }
                service.recordEvaluation(proposal, result);
                yield new ApprovalEvaluation.RequireHuman(List.copyOf(result.reasons()));
            }
        };
    }

    /**
     * Affected targets besides the main target that the approving policy does not cover alone. An affected resource
     * counts as a target of the change request's service offering (e.g. a rollout of the offering over several
     * resources), an affected instance with its own resource and offering.
     */
    private List<UUID> uncoveredAffectedTargets(ChangeRequest cr, String approverRef) {
        var policyId = AutonomyPolicy.policyIdOfApproverRef(approverRef);
        var uncovered = new java.util.ArrayList<UUID>();
        for (var resourceId : cr.affectedResourceIds() == null ? List.<UUID>of() : cr.affectedResourceIds()) {
            if (!resourceId.equals(cr.targetResourceId())
                    && !coveredOnlyBy(policyId, resourceId, null, cr.serviceOfferingId())) {
                uncovered.add(resourceId);
            }
        }
        for (var instanceId : cr.affectedServiceInstanceIds() == null ? List.<UUID>of() : cr.affectedServiceInstanceIds()) {
            if (!instanceId.equals(cr.targetServiceInstanceId())
                    && !coveredOnlyBy(policyId, null, instanceId, cr.serviceOfferingId())) {
                uncovered.add(instanceId);
            }
        }
        return uncovered;
    }

    private boolean coveredOnlyBy(UUID policyId, UUID resourceId, UUID serviceInstanceId, UUID serviceOfferingId) {
        var covering = service.getCoveringPolicies(resourceId, serviceInstanceId, serviceOfferingId);
        return covering.size() == 1 && covering.get(0).policyId().equals(policyId);
    }

    private static boolean isFirmwareUpdate(ChangeRequest cr) {
        return cr.action() == ChangeRequestAction.FIRMWARE_UPDATE;
    }

    private static boolean isHuman(ChangeRequest cr) {
        return cr.requester() != null && cr.requester().type() == RequesterType.HUMAN;
    }

    /** Unknown origin counts as declared by the requester. */
    private static String recordedBy(RecordedBy recordedBy) {
        return recordedBy == RecordedBy.SLM ? ChangeProposal.RECORDED_BY_SLM : ChangeProposal.RECORDED_BY_REQUESTER;
    }

    private static List<UUID> affectedIds(ChangeRequest cr) {
        return java.util.stream.Stream.concat(
                cr.affectedResourceIds() == null ? java.util.stream.Stream.<UUID>empty() : cr.affectedResourceIds().stream(),
                cr.affectedServiceInstanceIds() == null ? java.util.stream.Stream.<UUID>empty() : cr.affectedServiceInstanceIds().stream()
        ).filter(java.util.Objects::nonNull).toList();
    }

    static ChangeProposal toProposal(ChangeRequest cr) {
        var changes = cr.changes() == null ? List.<ChangeProposal.Change>of() : cr.changes().stream()
                .map(c -> new ChangeProposal.Change(c.key(), c.oldValue(), c.newValue(), recordedBy(c.recordedBy())))
                .toList();
        var evidence = cr.evidence() == null ? List.<ChangeProposal.Evidence>of() : cr.evidence().stream()
                .map(e -> new ChangeProposal.Evidence(e.type(), e.status() == null ? null : e.status().name(),
                        e.ref(), e.summary(), recordedBy(e.recordedBy())))
                .toList();
        // a change without a single target (a rollout) is evaluated against the policy of its offering; that policy
        // must also cover every affected target alone (see uncoveredAffectedTargets)
        return new ChangeProposal(cr.id(), cr.action() == null ? null : cr.action().name(), cr.targetResourceId(),
                cr.targetServiceInstanceId(), cr.riskClass(), changes, evidence, cr.serviceOfferingId(), affectedIds(cr));
    }

    private static boolean hasSingleTarget(ChangeRequest cr) {
        return cr.targetResourceId() != null || cr.targetServiceInstanceId() != null;
    }

    /**
     * One proposal per target of a change request without a single target, as a single change of that target would
     * be: the per-target action (e.g. UPDATE or ROLLBACK for a rollout), the version change recorded by the SLM, the
     * other changes, the risk class and the evidence of the change request. Empty if what the change request does per
     * target is unknown (then it is not approved automatically).
     */
    List<ChangeProposal> perTargetProposals(ChangeRequest cr) {
        var handler = actionHandlers == null ? null : actionHandlers.orderedStream()
                .filter(h -> cr.action() != null && h.supports(cr.action())).findFirst().orElse(null);
        var perTarget = handler == null ? java.util.Optional.<ChangeRequestActionHandler.PerTargetChanges>empty()
                : handler.perTargetChanges(cr);
        if (perTarget.isEmpty() || perTarget.get().action() == null) {
            return List.of();
        }
        var whole = toProposal(cr);
        var otherChanges = whole.changes().stream()
                .filter(c -> !Change.KEY_VERSION.equals(c.key()))
                // the same update as below, as text for people; never drops what a requester declared
                .filter(c -> !(isFirmwareUpdate(cr) && c.key() != null && !c.declaredByRequester()
                        && c.key().startsWith(Change.KEY_RESOURCE_PREFIX)))
                .toList();
        return perTarget.get().targets().stream().map(t -> {
            var changes = new java.util.ArrayList<ChangeProposal.Change>();
            if (t.toVersionId() != null && !t.toVersionId().equals(t.fromVersionId())) {
                changes.add(new ChangeProposal.Change(Change.KEY_VERSION,
                        t.fromVersionId() == null ? null : t.fromVersionId().toString(), t.toVersionId().toString(),
                        ChangeProposal.RECORDED_BY_SLM));
            }
            if (isFirmwareUpdate(cr)) {
                changes.add(new ChangeProposal.Change(AutonomyPolicySpec.AllowedChange.KEY_FIRMWARE, t.fromVersion(),
                        t.toVersion(), ChangeProposal.RECORDED_BY_SLM));
            }
            changes.addAll(otherChanges);
            return new ChangeProposal(cr.id(), perTarget.get().action().name(), t.resourceId(), t.serviceInstanceId(),
                    cr.riskClass(), changes, whole.evidence(),
                    t.serviceOfferingId() != null ? t.serviceOfferingId() : cr.serviceOfferingId());
        }).toList();
    }
}
