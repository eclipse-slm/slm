package org.eclipse.slm.service_management.features.autonomy_policies.impl;

import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyDecision;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyLevel;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicy;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicyStatus;
import org.eclipse.slm.service_management.features.autonomy_policies.api.ChangeProposal;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.eclipse.slm.service_management.features.autonomy_policies.impl.TestPolicies.RESOURCE;
import static org.eclipse.slm.service_management.features.autonomy_policies.impl.TestPolicies.proposal;
import static org.eclipse.slm.service_management.features.autonomy_policies.impl.TestPolicies.spec;

class AutonomyPolicyEvaluatorTest {

    private static final Instant NOW = Instant.parse("2026-12-15T10:00:00Z");
    private final AutonomyPolicy policy = new AutonomyPolicy(UUID.randomUUID(), 3, AutonomyPolicyStatus.APPROVED,
            "hash", "a", NOW, "b", NOW, spec(RESOURCE));
    private final FakeChangeRequestHistory history = new FakeChangeRequestHistory();

    private org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyEvaluation eval(
            ChangeProposal proposal, AutonomyLevel level) {
        return AutonomyPolicyEvaluator.evaluate(proposal, policy, level, history, NOW);
    }

    @Test
    void classesThatNeedSeveralApprovalsAreNeverApprovedByAPolicy() {
        history.requiredApprovals.put(1, 1);
        assertThat(eval(proposal("5", "7"), AutonomyLevel.ENVELOPE).decision()).isEqualTo(AutonomyDecision.AUTO_APPROVE);
        history.requiredApprovals.put(1, 2);
        var result = eval(proposal("5", "7"), AutonomyLevel.ENVELOPE);
        assertThat(result.decision()).isEqualTo(AutonomyDecision.REQUIRE_HUMAN);
        assertThat(result.reasons()).containsExactly("Risk class 1 needs 2 approvals, an autonomy policy replaces only one");
    }

    @Test
    void noPolicyAbstains() {
        var result = AutonomyPolicyEvaluator.evaluate(proposal("5", "7"), null, AutonomyLevel.ENVELOPE, history, NOW);
        assertThat(result.decision()).isEqualTo(AutonomyDecision.ABSTAIN);
    }

    @Test
    void changeWithinEnvelopeIsApprovedWithReviewDeadline() {
        var result = eval(proposal("5", "7"), AutonomyLevel.ENVELOPE);
        assertThat(result.decision()).isEqualTo(AutonomyDecision.AUTO_APPROVE);
        assertThat(result.approverRef()).isEqualTo("policy:" + policy.policyId() + "@3");
        assertThat(result.reviewDueAt()).isEqualTo(NOW.plus(Duration.ofHours(4)));
        assertThat(result.reasons()).isEmpty();
    }

    @Test
    void proposeOnlyLevelRequiresHuman() {
        var result = eval(proposal("5", "7"), AutonomyLevel.PROPOSE_ONLY);
        assertThat(result.decision()).isEqualTo(AutonomyDecision.REQUIRE_HUMAN);
        assertThat(result.reasons()).singleElement().asString().contains("PROPOSE_ONLY");
    }

    @Test
    void valueOutOfRangeAndStepTooLargeAreEscalated() {
        var result = eval(proposal("5", "12"), AutonomyLevel.ENVELOPE);
        assertThat(result.decision()).isEqualTo(AutonomyDecision.REQUIRE_HUMAN);
        assertThat(result.reasons()).anyMatch(r -> r.contains("above the maximum"))
                .anyMatch(r -> r.contains("exceeds the maximum step"));
    }

    @Test
    void unknownKeyIsEscalated() {
        var p = new ChangeProposal(null, "UPDATE", RESOURCE, null, 1,
                List.of(new ChangeProposal.Change("logic", null, "new", "SLM")),
                List.of(new ChangeProposal.Evidence("TWIN_TEST", "PASSED", null, null, "SLM")));
        assertThat(eval(p, AutonomyLevel.ENVELOPE).reasons()).anyMatch(r -> r.contains("'logic' is not allowed"));
    }

    @Test
    void enumeratedValues() {
        var ok = new ChangeProposal(null, "UPDATE", RESOURCE, null, 0, List.of(new ChangeProposal.Change("mode", "normal", "slow", "SLM")),
                List.of(new ChangeProposal.Evidence("TWIN_TEST", "PASSED", null, null, "SLM")));
        var bad = new ChangeProposal(null, "UPDATE", RESOURCE, null, 0, List.of(new ChangeProposal.Change("mode", "normal", "turbo", "SLM")),
                List.of(new ChangeProposal.Evidence("TWIN_TEST", "PASSED", null, null, "SLM")));
        assertThat(eval(ok, AutonomyLevel.ENVELOPE).decision()).isEqualTo(AutonomyDecision.AUTO_APPROVE);
        assertThat(eval(bad, AutonomyLevel.ENVELOPE).decision()).isEqualTo(AutonomyDecision.REQUIRE_HUMAN);
    }

    @Test
    void riskClassAboveMaximumIsEscalated() {
        var p = new ChangeProposal(null, "UPDATE", RESOURCE, null, 2, List.of(new ChangeProposal.Change("timeout_s", "5", "6", "SLM")),
                List.of(new ChangeProposal.Evidence("TWIN_TEST", "PASSED", null, null, "SLM")));
        assertThat(eval(p, AutonomyLevel.ENVELOPE).reasons()).anyMatch(r -> r.contains("Risk class 2"));
    }

    @Test
    void missingEvidenceAndNoStructuredChangesAreEscalated() {
        var p = new ChangeProposal(null, "UPDATE", RESOURCE, null, 1, List.of(), List.of());
        assertThat(eval(p, AutonomyLevel.ENVELOPE).reasons())
                .anyMatch(r -> r.contains("no structured changes"))
                .anyMatch(r -> r.contains("Required evidence missing"));
    }

    @Test
    void rateLimitAndStacking() {
        history.autoApproved = 2;
        assertThat(eval(proposal("5", "6"), AutonomyLevel.ENVELOPE).reasons()).anyMatch(r -> r.contains("Rate limit"));
        history.autoApproved = 0;
        history.unreviewed = true;
        assertThat(eval(proposal("5", "6"), AutonomyLevel.ENVELOPE).reasons()).anyMatch(r -> r.contains("no stacking"));
    }

    @Test
    void onlyChangesAndEvidenceRecordedByTheSlmCount() {
        var declared = new ChangeProposal(null, "UPDATE", RESOURCE, null, 1,
                List.of(new ChangeProposal.Change("timeout_s", "5", "7", "REQUESTER")),
                List.of(new ChangeProposal.Evidence("TWIN_TEST", "PASSED", null, null, "REQUESTER")));
        assertThat(eval(declared, AutonomyLevel.ENVELOPE).reasons())
                .anyMatch(r -> r.contains("only declared by the requester"))
                .anyMatch(r -> r.contains("recorded by the SLM"));
    }

    @Test
    void onlyAllowedActions() {
        var undeploy = new ChangeProposal(null, "UNDEPLOY", RESOURCE, null, 1, proposal("5", "7").changes(),
                proposal("5", "7").evidence());
        assertThat(eval(undeploy, AutonomyLevel.ENVELOPE).reasons()).anyMatch(r -> r.contains("Action UNDEPLOY"));
        var update = new ChangeProposal(null, "UPDATE", RESOURCE, null, 1, proposal("5", "7").changes(),
                proposal("5", "7").evidence());
        assertThat(eval(update, AutonomyLevel.ENVELOPE).decision()).isEqualTo(AutonomyDecision.AUTO_APPROVE);
    }

    @Test
    void missingActionOrOriginIsNotTrusted() {
        var p = proposal("5", "7");
        var noAction = new ChangeProposal(p.changeRequestId(), null, RESOURCE, null, 1,
                List.of(new ChangeProposal.Change("timeout_s", "5", "7", null)), p.evidence());
        assertThat(eval(noAction, AutonomyLevel.ENVELOPE).reasons())
                .anyMatch(r -> r.contains("Action of the change is unknown"))
                .anyMatch(r -> r.contains("only declared by the requester"));
        assertThat(eval(noAction.asDryRun(), AutonomyLevel.ENVELOPE).decision()).isEqualTo(AutonomyDecision.AUTO_APPROVE);
    }

    @Test
    void rateLimitAndStackingCountPerTargetNeverPerOffering() {
        var instance = UUID.randomUUID();
        var offering = UUID.randomUUID();
        var base = proposal("5", "7");
        var proposal = base.withTarget(RESOURCE, instance, offering);

        assertThat(AutonomyPolicyEvaluator.targetIds(proposal)).containsExactly(RESOURCE, instance);
        assertThat(eval(proposal, AutonomyLevel.ENVELOPE).decision()).isEqualTo(AutonomyDecision.AUTO_APPROVE);
        assertThat(history.askedTargetIds).isNotEmpty()
                .allSatisfy(ids -> assertThat(ids).containsExactly(RESOURCE, instance));
    }

    @Test
    void rateLimitAlsoCountsTheAffectedTargets() {
        var affectedInstance = UUID.randomUUID();
        var affectedResource = UUID.randomUUID();
        var base = proposal("5", "7");
        var rollout = new ChangeProposal(base.changeRequestId(), base.action(), RESOURCE, null, 1, base.changes(),
                base.evidence(), null, List.of(affectedInstance, affectedResource, RESOURCE));

        eval(rollout, AutonomyLevel.ENVELOPE);

        assertThat(history.askedRateLimitTargetIds).singleElement()
                .satisfies(ids -> assertThat(ids).containsExactly(RESOURCE, affectedInstance, affectedResource));
        // the no-stacking rule still looks at the main target only
        assertThat(history.askedTargetIds).anySatisfy(ids -> assertThat(ids).containsExactly(RESOURCE));
    }

    @Test
    void autoApprovalCarriesTheContentHashOfThePolicyVersion() {
        var result = eval(proposal("5", "7"), AutonomyLevel.ENVELOPE);
        assertThat(result.decision()).isEqualTo(AutonomyDecision.AUTO_APPROVE);
        assertThat(result.contentHash()).isEqualTo("hash");
    }
}
