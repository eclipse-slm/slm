package org.eclipse.slm.service_management.features.autonomy_policies.impl;

import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyDecision;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyEvaluation;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyLevel;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicy;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicySpec;
import org.eclipse.slm.service_management.features.autonomy_policies.api.ChangeProposal;
import org.eclipse.slm.service_management.features.autonomy_policies.api.ChangeRequestHistory;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import static org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicySpec.AllowedChange.KEY_FIRMWARE;

/**
 * Evaluates a change proposal against an approved autonomy policy. Pure logic without persistence: the policy, the
 * current autonomy level and the change request history are passed in.
 */
public final class AutonomyPolicyEvaluator {

    private AutonomyPolicyEvaluator() {
    }

    public static AutonomyEvaluation evaluate(ChangeProposal proposal, AutonomyPolicy policy, AutonomyLevel level,
                                              ChangeRequestHistory history, Instant now) {
        return evaluate(proposal, policy, level, history, now, 0);
    }

    /** @param sameChange changes the same change request makes to this resource before this one (a rollout) */
    private static AutonomyEvaluation evaluate(ChangeProposal proposal, AutonomyPolicy policy, AutonomyLevel level,
                                               ChangeRequestHistory history, Instant now, long sameChange) {
        if (policy == null) {
            return AutonomyEvaluation.abstain();
        }
        var spec = policy.spec();
        var reasons = new ArrayList<String>();

        if (level == AutonomyLevel.PROPOSE_ONLY) {
            reasons.add("Autonomy level of the target is PROPOSE_ONLY");
            return requireHuman(policy, level, reasons);
        }

        var envelope = spec.envelope();

        if (proposal.riskClass() == null) {
            reasons.add("Risk class of the change is unknown");
        } else if (proposal.riskClass() > envelope.maxRiskClass()) {
            reasons.add("Risk class " + proposal.riskClass() + " exceeds the maximum " + envelope.maxRiskClass()
                    + " of the envelope");
        } else {
            // a policy is the decision of one person: never for classes that need the approvals of several
            var required = history.requiredApprovals(proposal.riskClass());
            if (required.isPresent() && required.getAsInt() > 1) {
                reasons.add("Risk class " + proposal.riskClass() + " needs " + required.getAsInt()
                        + " approvals, an autonomy policy replaces only one");
            }
        }

        if (proposal.action() == null) {
            reasons.add("Action of the change is unknown");
        } else if (envelope.effectiveAllowedActions().stream().noneMatch(a -> a.equalsIgnoreCase(proposal.action()))) {
            reasons.add("Action " + proposal.action() + " is not allowed by the envelope (allowed: "
                    + envelope.effectiveAllowedActions() + ")");
        }

        if (proposal.changes().isEmpty()) {
            reasons.add("The change request contains no structured changes");
        }
        if (AutonomyPolicySpec.ACTION_FIRMWARE_UPDATE.equalsIgnoreCase(proposal.action())
                && proposal.changes().stream().noneMatch(c -> KEY_FIRMWARE.equals(c.key()))) {
            reasons.add("The firmware versions of the update are unknown");
        }
        for (var change : proposal.changes()) {
            if (change.declaredByRequester()) {
                reasons.add("Change of '" + change.key() + "' was only declared by the requester and cannot be verified");
                continue;
            }
            checkChange(change, envelope.allowedChanges(), reasons);
        }

        for (var required : envelope.requiredEvidence()) {
            var present = proposal.evidence().stream().anyMatch(e ->
                    required.type().equalsIgnoreCase(e.type()) && required.status().equalsIgnoreCase(e.status())
                            && (!e.declaredByRequester() || required.requesterEvidenceAccepted()));
            if (!present) {
                reasons.add("Required evidence missing: " + required.type() + " with status " + required.status()
                        + (required.requesterEvidenceAccepted() ? "" : " recorded by the SLM"));
            }
        }

        var targetIds = targetIds(proposal);
        if (envelope.rateLimit() != null) {
            // per target incl. the further affected ones, over all policies
            var rateTargetIds = rateLimitTargetIds(proposal);
            var since = now.minus(Duration.parse(envelope.rateLimit().window()));
            var count = history.countAutoApprovedSince(rateTargetIds, since) + sameChange;
            if (count >= envelope.rateLimit().maxChanges()) {
                reasons.add("Rate limit reached: " + count + " automatic approvals within "
                        + envelope.rateLimit().window() + (sameChange == 0 ? "" : " incl. " + sameChange
                        + " other target(s) of this change on the same resource")
                        + " (max " + envelope.rateLimit().maxChanges() + ")");
            }
        }

        if (!envelope.stackingAllowed() && history.hasUnreviewedAutoApproval(targetIds)) {
            reasons.add("An earlier automatic approval on this target is not yet reviewed (no stacking)");
        }

        if (!reasons.isEmpty()) {
            return requireHuman(policy, level, reasons);
        }

        Instant reviewDueAt = null;
        if (spec.review() != null && spec.review().window() != null) {
            reviewDueAt = now.plus(Duration.parse(spec.review().window()));
        }
        return new AutonomyEvaluation(AutonomyDecision.AUTO_APPROVE, policy.policyId(), policy.version(), level,
                policy.approverRef(), reviewDueAt, List.of(), policy.contentHash());
    }

    /**
     * Ids the rate limit and the stacking rule count change requests by: the target resource and instance. Never the
     * service offering: an instance shares the count with its resource (and so with the other instances on it), not
     * with all instances of the offering.
     */
    static List<UUID> targetIds(ChangeProposal proposal) {
        return Stream.of(proposal.targetResourceId(), proposal.targetServiceInstanceId())
                .filter(java.util.Objects::nonNull).toList();
    }

    /** {@link #targetIds} plus the further resources and instances the change touches. */
    static List<UUID> rateLimitTargetIds(ChangeProposal proposal) {
        return Stream.concat(targetIds(proposal).stream(), proposal.affectedIds().stream()).distinct().toList();
    }

    /**
     * Evaluates a change without a single target (a rollout), given as the proposal of the whole change and one
     * proposal per target with what it does to that target (action and version as for a single change). Approved
     * automatically only if the envelope allows the action of the whole change (e.g. {@code ROLLOUT}), sets
     * {@code maxTargets} and the change has at most that many targets, and the change of every target would be
     * approved on its own (risk class, action, allowed changes, evidence, rate limit and no stacking per target).
     * The rate limit counts the targets of this change too: every instance changed on a resource is one change of it.
     */
    public static AutonomyEvaluation evaluateTargets(ChangeProposal whole, List<ChangeProposal> perTarget,
                                                     AutonomyPolicy policy, AutonomyLevel level,
                                                     ChangeRequestHistory history, Instant now) {
        if (policy == null) {
            return AutonomyEvaluation.abstain();
        }
        var reasons = new ArrayList<String>();
        if (level == AutonomyLevel.PROPOSE_ONLY) {
            reasons.add("Autonomy level of the target is PROPOSE_ONLY");
            return requireHuman(policy, level, reasons);
        }
        var envelope = policy.spec().envelope();
        if (whole.action() == null) {
            reasons.add("Action of the change is unknown");
        } else if (envelope.effectiveAllowedActions().stream().noneMatch(a -> a.equalsIgnoreCase(whole.action()))) {
            reasons.add("Action " + whole.action() + " is not allowed by the envelope (allowed: "
                    + envelope.effectiveAllowedActions() + ")");
        }
        if (envelope.maxTargets() == null) {
            reasons.add("The envelope sets no maxTargets: changes of several targets are not approved automatically");
        } else if (perTarget.size() > envelope.maxTargets()) {
            reasons.add("The change has " + perTarget.size() + " targets, more than maxTargets "
                    + envelope.maxTargets() + " of the envelope");
        }
        if (perTarget.isEmpty()) {
            reasons.add("What the change does to each target is unknown");
        }
        if (!reasons.isEmpty()) {
            // not approved whatever the targets are: maxTargets also bounds how many of them are looked up
            return requireHuman(policy, level, reasons);
        }
        var changesPerResource = new java.util.HashMap<UUID, Long>();
        for (var target : perTarget) {
            var onResource = target.targetResourceId() == null ? 1L
                    : changesPerResource.merge(target.targetResourceId(), 1L, Long::sum);
            var result = evaluate(target, policy, level, history, now, onResource - 1);
            if (result.decision() != AutonomyDecision.AUTO_APPROVE) {
                var label = target.targetServiceInstanceId() != null ? target.targetServiceInstanceId()
                        : target.targetResourceId();
                result.reasons().forEach(reason -> reasons.add("Target " + label + ": " + reason));
            }
        }
        if (!reasons.isEmpty()) {
            return requireHuman(policy, level, reasons);
        }
        Instant reviewDueAt = null;
        if (policy.spec().review() != null && policy.spec().review().window() != null) {
            reviewDueAt = now.plus(Duration.parse(policy.spec().review().window()));
        }
        return new AutonomyEvaluation(AutonomyDecision.AUTO_APPROVE, policy.policyId(), policy.version(), level,
                policy.approverRef(), reviewDueAt, List.of(), policy.contentHash());
    }

    private static AutonomyEvaluation requireHuman(AutonomyPolicy policy, AutonomyLevel level, List<String> reasons) {
        return new AutonomyEvaluation(AutonomyDecision.REQUIRE_HUMAN, policy.policyId(), policy.version(), level,
                null, null, List.copyOf(reasons));
    }

    private static void checkChange(ChangeProposal.Change change, List<AutonomyPolicySpec.AllowedChange> allowedChanges,
                                    List<String> reasons) {
        var allowed = allowedChanges.stream().filter(a -> a.key().equals(change.key())).findFirst();
        if (allowed.isEmpty()) {
            reasons.add("Change of '" + change.key() + "' is not allowed by the envelope");
            return;
        }
        var rule = allowed.get();
        if (rule.allowedValues() != null && !rule.allowedValues().isEmpty()) {
            if (!rule.allowedValues().contains(change.newValue())) {
                reasons.add("Value '" + change.newValue() + "' of '" + change.key() + "' is not one of "
                        + rule.allowedValues());
            }
        }
        if (KEY_FIRMWARE.equals(change.key())) {
            FirmwareVersion.violation(change.oldValue(), change.newValue(), rule.maxVersionJump())
                    .ifPresent(reasons::add);
            return;
        }
        if (rule.min() == null && rule.max() == null && rule.maxStep() == null) {
            if (rule.allowedValues() == null || rule.allowedValues().isEmpty()) {
                // refused when a policy is saved; never means "any value"
                reasons.add("The envelope sets no limit for '" + change.key() + "'");
            }
            return;
        }
        var newValue = parseNumber(change.newValue());
        if (newValue == null) {
            reasons.add("Value '" + change.newValue() + "' of '" + change.key() + "' is not a number");
            return;
        }
        if (rule.min() != null && newValue.compareTo(BigDecimal.valueOf(rule.min())) < 0) {
            reasons.add("Value " + change.newValue() + " of '" + change.key() + "' is below the minimum " + rule.min());
        }
        if (rule.max() != null && newValue.compareTo(BigDecimal.valueOf(rule.max())) > 0) {
            reasons.add("Value " + change.newValue() + " of '" + change.key() + "' is above the maximum " + rule.max());
        }
        if (rule.maxStep() != null) {
            var oldValue = parseNumber(change.oldValue());
            if (oldValue == null) {
                reasons.add("Old value of '" + change.key() + "' is unknown, step size cannot be checked");
            } else if (newValue.subtract(oldValue).abs().compareTo(BigDecimal.valueOf(rule.maxStep())) > 0) {
                reasons.add("Step of '" + change.key() + "' from " + change.oldValue() + " to " + change.newValue()
                        + " exceeds the maximum step " + rule.maxStep());
            }
        }
    }

    private static BigDecimal parseNumber(String value) {
        if (value == null) {
            return null;
        }
        try {
            return new BigDecimal(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
