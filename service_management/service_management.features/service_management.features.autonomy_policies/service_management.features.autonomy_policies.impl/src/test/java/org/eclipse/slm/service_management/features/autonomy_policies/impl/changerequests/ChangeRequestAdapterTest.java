package org.eclipse.slm.service_management.features.autonomy_policies.impl.changerequests;

import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyDecision;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyEvaluation;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyLevel;
import org.eclipse.slm.service_management.features.autonomy_policies.impl.AutonomyPolicyService;
import org.eclipse.slm.service_management.features.autonomy_policies.impl.persistence.AutonomyPolicyVersionJpaRepository;
import org.eclipse.slm.service_management.features.change_requests.api.Approval;
import org.eclipse.slm.service_management.features.change_requests.api.ApprovalDecision;
import org.eclipse.slm.service_management.features.change_requests.api.ApproverType;
import org.eclipse.slm.service_management.features.change_requests.api.Change;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequest;
import org.eclipse.slm.service_management.features.change_requests.api.Evidence;
import org.eclipse.slm.service_management.features.change_requests.api.EvidenceStatus;
import org.eclipse.slm.service_management.features.change_requests.api.RecordedBy;
import org.eclipse.slm.service_management.features.change_requests.api.ReviewStatus;
import org.eclipse.slm.service_management.features.change_requests.api.RiskClass;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ApprovalEvaluation;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ChangeRequestActionHandler;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ChangeRequestQueries;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ChangeRequestAdapterTest {

    private static final UUID TARGET = UUID.randomUUID();
    private static final UUID POLICY = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-15T10:00:00Z");
    private static final RiskClass CLASS_1 = new RiskClass(1, "param", null, 1, Set.of(), Set.of(), true, false);
    private static final RiskClass CLASS_0_AUTO = new RiskClass(0, "read", null, 0, Set.of(), Set.of(), true, true);

    static ChangeRequest changeRequest(UUID id, ReviewStatus reviewStatus, Instant reviewDueAt, Approval... approvals) {
        return changeRequest(id, List.of(), reviewStatus, reviewDueAt, approvals);
    }

    static ChangeRequest changeRequest(UUID id, List<UUID> affectedInstances, ReviewStatus reviewStatus,
                                       Instant reviewDueAt, Approval... approvals) {
        return changeRequest(id, null, affectedInstances, reviewStatus, reviewDueAt, approvals);
    }

    static ChangeRequest changeRequest(UUID id, org.eclipse.slm.service_management.features.change_requests.api.Requester
                                               requester, List<UUID> affectedInstances, ReviewStatus reviewStatus,
                                       Instant reviewDueAt, Approval... approvals) {
        return changeRequest(id, requester, List.of(TARGET), affectedInstances, null, reviewStatus, reviewDueAt,
                approvals);
    }

    static ChangeRequest changeRequest(UUID id, List<UUID> affectedResources, List<UUID> affectedInstances,
                                       UUID serviceOfferingId, ReviewStatus reviewStatus, Instant reviewDueAt,
                                       Approval... approvals) {
        return changeRequest(id, null, affectedResources, affectedInstances, serviceOfferingId, reviewStatus,
                reviewDueAt, approvals);
    }

    static ChangeRequest changeRequest(UUID id, org.eclipse.slm.service_management.features.change_requests.api.Requester
                                               requester, List<UUID> affectedResources, List<UUID> affectedInstances,
                                       UUID serviceOfferingId, ReviewStatus reviewStatus, Instant reviewDueAt,
                                       Approval... approvals) {
        return new ChangeRequest(id, "t", null, null, null, null, TARGET, null, null, affectedResources,
                affectedInstances, null, serviceOfferingId, null, null, List.of(),
                1, 1, requester, null, null, null, null, null,
                List.of(new Change("timeout_s", "5", "7", RecordedBy.SLM)),
                List.of(new Evidence("TWIN_TEST", EvidenceStatus.PASSED, "job", null, RecordedBy.SLM)),
                List.of(approvals), List.of(), List.of(), null, null, null, null, reviewStatus, reviewDueAt, false,
                NOW, NOW, NOW, null, List.of());
    }

    static Approval policyApproval(String ref) {
        return new Approval(ApproverType.POLICY, ref, null, ApprovalDecision.APPROVED, null, NOW);
    }

    @Test
    void everyAffectedTargetMustBeCoveredByTheApprovingPolicy() {
        var service = mock(AutonomyPolicyService.class);
        var evaluator = new AutonomyApprovalPolicyEvaluator(service);
        var other = UUID.randomUUID();
        var cr = changeRequest(UUID.randomUUID(), List.of(other), ReviewStatus.NOT_REQUIRED, null);
        when(service.evaluateForChangeRequest(any())).thenReturn(new AutonomyEvaluation(AutonomyDecision.AUTO_APPROVE,
                POLICY, 2, AutonomyLevel.ENVELOPE, "policy:" + POLICY + "@2", null, List.of()));
        when(service.getCoveringPolicies(null, other, null)).thenReturn(List.of());
        assertThat(evaluator.evaluate(cr, CLASS_1)).isInstanceOf(ApprovalEvaluation.RequireHuman.class);
    }

    private static org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicy approved(UUID policyId) {
        return new org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicy(policyId, 2,
                org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicyStatus.APPROVED,
                "hash", "a", NOW, "b", NOW, null);
    }

    @Test
    void affectedTargetsOfARolloutAreCoveredViaTheOffering() {
        var service = mock(AutonomyPolicyService.class);
        var evaluator = new AutonomyApprovalPolicyEvaluator(service);
        var offering = UUID.randomUUID();
        var otherResource = UUID.randomUUID();
        var otherInstance = UUID.randomUUID();
        var cr = changeRequest(UUID.randomUUID(), List.of(TARGET, otherResource), List.of(otherInstance), offering,
                ReviewStatus.NOT_REQUIRED, null);
        when(service.evaluateForChangeRequest(any())).thenReturn(new AutonomyEvaluation(AutonomyDecision.AUTO_APPROVE,
                POLICY, 2, AutonomyLevel.ENVELOPE, "policy:" + POLICY + "@2", null, List.of()));
        // only covered via the offering of the change request (the policy lists no resource or instance)
        when(service.getCoveringPolicies(otherResource, null, offering)).thenReturn(List.of(approved(POLICY)));
        when(service.getCoveringPolicies(null, otherInstance, offering)).thenReturn(List.of(approved(POLICY)));

        assertThat(evaluator.evaluate(cr, CLASS_1)).isInstanceOf(ApprovalEvaluation.AutoApprove.class);
        verify(service).evaluateForChangeRequest(org.mockito.ArgumentMatchers.argThat(
                p -> offering.equals(p.targetServiceOfferingId())));
    }

    @Test
    void affectedTargetCoveredByAnotherPolicyToo() {
        var service = mock(AutonomyPolicyService.class);
        var evaluator = new AutonomyApprovalPolicyEvaluator(service);
        var offering = UUID.randomUUID();
        var otherInstance = UUID.randomUUID();
        var cr = changeRequest(UUID.randomUUID(), List.of(TARGET), List.of(otherInstance), offering,
                ReviewStatus.NOT_REQUIRED, null);
        when(service.evaluateForChangeRequest(any())).thenReturn(new AutonomyEvaluation(AutonomyDecision.AUTO_APPROVE,
                POLICY, 2, AutonomyLevel.ENVELOPE, "policy:" + POLICY + "@2", null, List.of()));
        // e.g. the offering policy and a policy for the instance itself
        when(service.getCoveringPolicies(null, otherInstance, offering))
                .thenReturn(List.of(approved(POLICY), approved(UUID.randomUUID())));

        assertThat(evaluator.evaluate(cr, CLASS_1)).isEqualTo(new ApprovalEvaluation.RequireHuman(
                List.of("Affected targets not covered by the policy alone: [" + otherInstance + "]")));
    }

    @Test
    void failedEvaluationLeavesTheDecisionToAPerson() {
        var service = mock(AutonomyPolicyService.class);
        var evaluator = new AutonomyApprovalPolicyEvaluator(service);
        var cr = changeRequest(UUID.randomUUID(), ReviewStatus.NOT_REQUIRED, null);
        when(service.evaluateForChangeRequest(any())).thenThrow(new IllegalStateException("db down"));
        assertThat(evaluator.evaluate(cr, CLASS_1)).isEqualTo(
                new ApprovalEvaluation.RequireHuman(List.of("Autonomy policy could not be evaluated")));
    }

    @Test
    void policyNeverReplacesSeveralApprovals() {
        var service = mock(AutonomyPolicyService.class);
        var evaluator = new AutonomyApprovalPolicyEvaluator(service);
        var cr = changeRequest(UUID.randomUUID(), ReviewStatus.NOT_REQUIRED, null);
        when(service.evaluateForChangeRequest(any())).thenReturn(new AutonomyEvaluation(AutonomyDecision.AUTO_APPROVE,
                POLICY, 2, AutonomyLevel.ENVELOPE, "policy:" + POLICY + "@2", null, List.of()));
        var twoApprovals = new RiskClass(1, "param", null, 2, Set.of(), Set.of(), true, false);
        assertThat(evaluator.evaluate(cr, twoApprovals)).isEqualTo(new ApprovalEvaluation.RequireHuman(
                List.of("Risk class 1 needs 2 approvals, an autonomy policy replaces only one")));
        verify(service).recordEvaluation(any(), org.mockito.ArgumentMatchers.argThat(
                e -> e.decision() == AutonomyDecision.REQUIRE_HUMAN));
    }

    @Test
    void mapsDecisionsAndRecordsOnlyAppliedOnes() {
        var service = mock(AutonomyPolicyService.class);
        var evaluator = new AutonomyApprovalPolicyEvaluator(service);
        var cr = changeRequest(UUID.randomUUID(), ReviewStatus.NOT_REQUIRED, null);

        var approve = new AutonomyEvaluation(AutonomyDecision.AUTO_APPROVE, POLICY, 2, AutonomyLevel.ENVELOPE,
                "policy:" + POLICY + "@2", NOW.plusSeconds(3600), List.of());
        when(service.evaluateForChangeRequest(any())).thenReturn(approve);
        assertThat(evaluator.evaluate(cr, CLASS_1))
                .isEqualTo(new ApprovalEvaluation.AutoApprove("policy:" + POLICY + "@2", NOW.plusSeconds(3600)));
        verify(service).recordEvaluation(any(), eq(approve));

        var human = new AutonomyEvaluation(AutonomyDecision.REQUIRE_HUMAN, POLICY, 2, AutonomyLevel.ENVELOPE,
                null, null, List.of("too large"));
        when(service.evaluateForChangeRequest(any())).thenReturn(human);
        assertThat(evaluator.evaluate(cr, CLASS_1)).isEqualTo(new ApprovalEvaluation.RequireHuman(List.of("too large")));
        // for a non-human requester the policy restricts even a class that approves by itself
        assertThat(evaluator.evaluate(cr, CLASS_0_AUTO)).isInstanceOf(ApprovalEvaluation.RequireHuman.class);

        when(service.evaluateForChangeRequest(any())).thenReturn(AutonomyEvaluation.abstain());
        assertThat(evaluator.evaluate(cr, CLASS_1)).isInstanceOf(ApprovalEvaluation.Abstain.class);
    }

    @Test
    void personsChangeThePolicyDoesNotApproveTakesTheNormalWayWithoutPolicyReasons() {
        var service = mock(AutonomyPolicyService.class);
        var evaluator = new AutonomyApprovalPolicyEvaluator(service);
        var person = new org.eclipse.slm.service_management.features.change_requests.api.Requester("fabos", "fabos",
                org.eclipse.slm.service_management.features.change_requests.api.RequesterType.HUMAN);
        var cr = changeRequest(UUID.randomUUID(), person, List.of(), ReviewStatus.NOT_REQUIRED, null);

        when(service.evaluateForChangeRequest(any())).thenReturn(new AutonomyEvaluation(AutonomyDecision.REQUIRE_HUMAN,
                POLICY, 2, AutonomyLevel.ENVELOPE, null, null, List.of("Action DEPLOY is not allowed by the envelope")));
        assertThat(evaluator.evaluate(cr, CLASS_1)).isInstanceOf(ApprovalEvaluation.Abstain.class);
        assertThat(evaluator.evaluate(cr, CLASS_0_AUTO)).isInstanceOf(ApprovalEvaluation.Abstain.class);

        when(service.evaluateForChangeRequest(any())).thenReturn(new AutonomyEvaluation(AutonomyDecision.AUTO_APPROVE,
                POLICY, 2, AutonomyLevel.ENVELOPE, "policy:" + POLICY + "@2", null, List.of()));
        var twoApprovals = new RiskClass(1, "param", null, 2, Set.of(), Set.of(), true, false);
        assertThat(evaluator.evaluate(cr, twoApprovals)).isInstanceOf(ApprovalEvaluation.Abstain.class);
        verify(service, never()).recordEvaluation(any(), any());

        // inside the envelope the policy approves a person's change as well (intended)
        assertThat(evaluator.evaluate(cr, CLASS_1))
                .isEqualTo(new ApprovalEvaluation.AutoApprove("policy:" + POLICY + "@2", null));
    }

    @Test
    void proposalCarriesStructuredChangesAndEvidence() {
        var proposal = AutonomyApprovalPolicyEvaluator.toProposal(changeRequest(UUID.randomUUID(), null, null));
        assertThat(proposal.targetResourceId()).isEqualTo(TARGET);
        assertThat(proposal.targetServiceOfferingId()).isNull();
        var offering = UUID.randomUUID();
        assertThat(AutonomyApprovalPolicyEvaluator.toProposal(changeRequest(UUID.randomUUID(), List.of(TARGET),
                List.of(), offering, null, null)).targetServiceOfferingId()).isEqualTo(offering);
        assertThat(proposal.changes()).singleElement().satisfies(c -> assertThat(c.newValue()).isEqualTo("7"));
        assertThat(proposal.evidence()).singleElement().satisfies(e -> assertThat(e.status()).isEqualTo("PASSED"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void historyCountsPolicyApprovalsAndFindsUnreviewed() {
        var queries = mock(ChangeRequestQueries.class);
        ObjectProvider<ChangeRequestQueries> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(queries);
        var adapter = new ChangeRequestHistoryAdapter(provider, mock(AutonomyPolicyVersionJpaRepository.class));

        var mine = changeRequest(UUID.randomUUID(), ReviewStatus.PENDING, NOW.minusSeconds(1),
                policyApproval("policy:" + POLICY + "@1"));
        var other = changeRequest(UUID.randomUUID(), ReviewStatus.NOT_REQUIRED, null,
                policyApproval("risk-class:0"));
        when(queries.findByTargets(any(), any())).thenReturn(List.of(mine, other));

        assertThat(adapter.countAutoApprovedSince(POLICY, List.of(TARGET), NOW.minusSeconds(3600))).isEqualTo(1);
        assertThat(adapter.hasUnreviewedAutoApproval(List.of(TARGET))).isTrue();
        verify(provider, never()).getObject();
        // one batch call each; the rate limit passes the start of its window as lower bound, stacking looks at all
        verify(queries).findByTargets(List.of(TARGET), NOW.minusSeconds(3600));
        verify(queries).findByTargets(List.of(TARGET), null);
        verify(queries, never()).findByTarget(any(), any(), any());
    }

    private static org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicy offeringPolicy(
            UUID offering, int maxChanges, boolean allowStacking) {
        var spec = new org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicySpec("p", null,
                new org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicySpec.Scope(
                        null, null, List.of(offering)),
                new org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicySpec.Envelope(1,
                        null, List.of(new org.eclipse.slm.service_management.features.autonomy_policies.api
                                .AutonomyPolicySpec.AllowedChange("timeout_s", 2.0, 10.0, null, null)),
                        new org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicySpec
                                .RateLimit(maxChanges, "PT8H"), List.of(), allowStacking),
                null);
        return new org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicy(POLICY, 1,
                org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicyStatus.APPROVED,
                "hash", "a", NOW, "b", NOW, spec);
    }

    private static org.eclipse.slm.service_management.features.autonomy_policies.api.ChangeProposal update(
            UUID resource, UUID instance, UUID offering) {
        return new org.eclipse.slm.service_management.features.autonomy_policies.api.ChangeProposal(UUID.randomUUID(),
                "UPDATE", resource, instance, 1,
                List.of(new org.eclipse.slm.service_management.features.autonomy_policies.api.ChangeProposal.Change(
                        "timeout_s", "5", "7", "SLM")), List.of(), offering);
    }

    /**
     * Rate limit and no-stacking count per resource and per instance, never per offering: two instances of one
     * offering on one resource share them (a change request on an instance has the instance's resource as target),
     * an instance of the same offering on another resource does not.
     */
    @Test
    @SuppressWarnings("unchecked")
    void instancesOfAnOfferingOnOneResourceShareRateLimitAndStacking() {
        var queries = mock(ChangeRequestQueries.class);
        ObjectProvider<ChangeRequestQueries> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(queries);
        var history = new ChangeRequestHistoryAdapter(provider, mock(AutonomyPolicyVersionJpaRepository.class));
        var offering = UUID.randomUUID();
        var instanceB = UUID.randomUUID();
        var otherResource = UUID.randomUUID();
        var instanceC = UUID.randomUUID();
        // an automatic approval on instance A on the resource TARGET, review still pending
        var onA = changeRequest(UUID.randomUUID(), ReviewStatus.PENDING, NOW.plusSeconds(3600),
                policyApproval("policy:" + POLICY + "@1"));
        when(queries.findByTargets(org.mockito.ArgumentMatchers.argThat(ids -> ids != null && ids.contains(TARGET)),
                any())).thenReturn(List.of(onA));
        when(queries.findRiskClass(1)).thenReturn(java.util.Optional.of(CLASS_1));

        var stacked = org.eclipse.slm.service_management.features.autonomy_policies.impl.AutonomyPolicyEvaluator
                .evaluate(update(TARGET, instanceB, offering), offeringPolicy(offering, 5, false), AutonomyLevel.ENVELOPE,
                        history, NOW);
        assertThat(stacked.decision()).isEqualTo(AutonomyDecision.REQUIRE_HUMAN);
        assertThat(stacked.reasons()).singleElement().asString().contains("not yet reviewed");

        var limited = org.eclipse.slm.service_management.features.autonomy_policies.impl.AutonomyPolicyEvaluator
                .evaluate(update(TARGET, instanceB, offering), offeringPolicy(offering, 1, true), AutonomyLevel.ENVELOPE,
                        history, NOW);
        assertThat(limited.decision()).isEqualTo(AutonomyDecision.REQUIRE_HUMAN);
        assertThat(limited.reasons()).singleElement().asString().startsWith("Rate limit reached: 1");

        var elsewhere = org.eclipse.slm.service_management.features.autonomy_policies.impl.AutonomyPolicyEvaluator
                .evaluate(update(otherResource, instanceC, offering), offeringPolicy(offering, 1, false),
                        AutonomyLevel.ENVELOPE, history, NOW);
        assertThat(elsewhere.decision()).isEqualTo(AutonomyDecision.AUTO_APPROVE);
    }

    /**
     * A rollout is evaluated by its offering with one proposal per target, as a single change of that target: the
     * per-target action, the version change recorded by the SLM, the other changes, risk class and evidence.
     */
    @Test
    @SuppressWarnings("unchecked")
    void rolloutIsEvaluatedByItsOfferingTargetByTarget() {
        var service = mock(AutonomyPolicyService.class);
        var handler = mock(ChangeRequestActionHandler.class);
        ObjectProvider<ChangeRequestActionHandler> handlers = mock(ObjectProvider.class);
        when(handlers.orderedStream()).thenAnswer(inv -> java.util.stream.Stream.of(handler));
        when(handler.supports(org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestAction.ROLLOUT))
                .thenReturn(true);
        var evaluator = new AutonomyApprovalPolicyEvaluator(service, handlers);
        var offering = UUID.randomUUID();
        var resource = UUID.randomUUID();
        var instances = List.of(UUID.randomUUID(), UUID.randomUUID());
        var from = UUID.randomUUID();
        var to = UUID.randomUUID();
        var rollout = rollout(offering, List.of(resource), instances);
        when(handler.perTargetChanges(rollout)).thenReturn(java.util.Optional.of(
                new ChangeRequestActionHandler.PerTargetChanges(
                        org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestAction.UPDATE,
                        instances.stream().map(i -> new ChangeRequestActionHandler.TargetChange(i, resource, offering,
                                from, to)).toList())));
        when(service.evaluateForChangeRequest(any(), any())).thenReturn(new AutonomyEvaluation(
                AutonomyDecision.AUTO_APPROVE, POLICY, 2, AutonomyLevel.ENVELOPE, "policy:" + POLICY + "@2", null,
                List.of()));
        when(service.getCoveringPolicies(any(), any(), eq(offering))).thenReturn(List.of(approved(POLICY)));

        assertThat(evaluator.evaluate(rollout, CLASS_1)).isInstanceOf(ApprovalEvaluation.AutoApprove.class);
        var perTarget = org.mockito.ArgumentCaptor.forClass(List.class);
        verify(service).evaluateForChangeRequest(org.mockito.ArgumentMatchers.argThat(p ->
                p.targetResourceId() == null && p.targetServiceInstanceId() == null
                        && offering.equals(p.targetServiceOfferingId()) && "ROLLOUT".equals(p.action())),
                perTarget.capture());
        List<org.eclipse.slm.service_management.features.autonomy_policies.api.ChangeProposal> proposals =
                perTarget.getValue();
        assertThat(proposals).hasSize(2).allSatisfy(p -> {
            assertThat(p.action()).isEqualTo("UPDATE");
            assertThat(p.targetResourceId()).isEqualTo(resource);
            assertThat(p.targetServiceOfferingId()).isEqualTo(offering);
            assertThat(p.riskClass()).isEqualTo(1);
            assertThat(p.changes()).contains(new org.eclipse.slm.service_management.features.autonomy_policies.api
                    .ChangeProposal.Change("version", from.toString(), to.toString(), "SLM"));
            assertThat(p.evidence()).singleElement().satisfies(e -> assertThat(e.type()).isEqualTo("TWIN_TEST"));
        });
        assertThat(proposals).extracting(p -> p.targetServiceInstanceId()).containsExactlyElementsOf(instances);
        verify(service).getCoveringPolicies(resource, null, offering);
        instances.forEach(i -> verify(service).getCoveringPolicies(null, i, offering));

        // what the rollout does per target unknown: evaluated with no targets (the envelope check then refuses)
        when(handler.perTargetChanges(any())).thenReturn(java.util.Optional.empty());
        evaluator.evaluate(rollout(offering, List.of(resource), instances), CLASS_1);
        verify(service).evaluateForChangeRequest(any(), org.mockito.ArgumentMatchers.argThat(List::isEmpty));

        // without an offering there is nothing a policy could cover
        var withoutOffering = rollout(null, List.of(resource), instances);
        assertThat(evaluator.evaluate(withoutOffering, CLASS_1)).isInstanceOf(ApprovalEvaluation.Abstain.class);
    }

    static ChangeRequest rollout(UUID offering, List<UUID> resources, List<UUID> instances) {
        return new ChangeRequest(UUID.randomUUID(), "rollout", null, null,
                org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestAction.ROLLOUT, null,
                null, null, UUID.randomUUID().toString(), resources, instances, null, offering, null, null, List.of(),
                1, 1, null, null, null, null, null, null,
                List.of(new Change("timeout_s", "5", "7", RecordedBy.SLM)),
                List.of(new Evidence("TWIN_TEST", EvidenceStatus.PASSED, "job", null, RecordedBy.SLM)),
                List.of(), List.of(), List.of(), null, null, null, null, ReviewStatus.NOT_REQUIRED, null, false,
                NOW, NOW, NOW, null, List.of());
    }
}
