package org.eclipse.slm.service_management.features.autonomy_policies.impl;

import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyAuditAction;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyDecision;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyLevel;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicy;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicyStatus;
import org.eclipse.slm.service_management.features.autonomy_policies.api.ChangeRequestHistory;
import org.eclipse.slm.service_management.features.autonomy_policies.api.exceptions.AutonomyPolicyConflictException;
import org.eclipse.slm.service_management.features.autonomy_policies.api.exceptions.AutonomyPolicyForbiddenException;
import org.eclipse.slm.service_management.features.autonomy_policies.api.exceptions.AutonomyPolicyInvalidException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.eclipse.slm.service_management.features.autonomy_policies.impl.TestPolicies.OTHER_RESOURCE;
import static org.eclipse.slm.service_management.features.autonomy_policies.impl.TestPolicies.RESOURCE;
import static org.eclipse.slm.service_management.features.autonomy_policies.impl.TestPolicies.proposal;
import static org.eclipse.slm.service_management.features.autonomy_policies.impl.TestPolicies.spec;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DataJpaTest
@ContextConfiguration(classes = AutonomyPolicyServiceIT.Config.class)
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
class AutonomyPolicyServiceIT {

    @Configuration
    @EntityScan(basePackages = "org.eclipse.slm.service_management.features.autonomy_policies.impl.persistence")
    @EnableJpaRepositories(basePackages = "org.eclipse.slm.service_management.features.autonomy_policies.impl.persistence")
    @Import({AutonomyPolicyService.class, DevicePolicyAccess.class,
            org.eclipse.slm.service_management.features.autonomy_policies.impl.changerequests.AutonomyApprovalPolicyEvaluator.class})
    static class Config {
        @Bean
        FakeChangeRequestHistory changeRequestHistory() {
            return new FakeChangeRequestHistory();
        }

        @Bean
        FakeServiceInstanceTargets serviceInstanceTargets() {
            return new FakeServiceInstanceTargets();
        }

        @Bean
        FakeRolloutActionHandler rolloutActionHandler() {
            return new FakeRolloutActionHandler();
        }
    }

    @Autowired
    private FakeRolloutActionHandler rolloutHandler;

    @Autowired
    private AutonomyPolicyService service;

    @Autowired
    private FakeChangeRequestHistory history;

    @Autowired
    private FakeServiceInstanceTargets instanceTargets;

    @Autowired
    private DevicePolicyAccess deviceAccess;

    @Autowired
    private org.eclipse.slm.service_management.features.autonomy_policies.impl.changerequests.AutonomyApprovalPolicyEvaluator
            approvalEvaluator;

    @MockitoBean
    private CurrentActor actor;

    @Autowired
    private org.eclipse.slm.service_management.features.autonomy_policies.impl.persistence.AutonomyLevelJpaRepository levels;

    @Autowired
    private org.springframework.transaction.PlatformTransactionManager transactionManager;

    @MockitoBean
    private AutonomyNotifier notifier;

    @BeforeEach
    void setUp() {
        history.autoApproved = 0;
        history.unreviewed = false;
        history.overdue.clear();
        history.requiredApprovals.clear();
        history.askedTargetIds.clear();
        instanceTargets.instances.clear();
        rolloutHandler.perTargetChanges = null;
        levels.deleteById(AutonomyPolicyService.GLOBAL_LEVEL_ID);
        service.ensureGlobalLevel();
        actAs("author", false);
    }

    private void actAs(String id, boolean mayApprove) {
        when(actor.id()).thenReturn(id);
        when(actor.mayApprovePolicies(org.mockito.ArgumentMatchers.anyInt())).thenReturn(mayApprove);
        when(actor.isAgent()).thenReturn(false);
        when(actor.isAdminPerson()).thenReturn(mayApprove);
    }

    private AutonomyPolicy createApprovedPolicy(UUID resource) {
        actAs("author", false);
        var draft = service.create(spec(resource));
        actAs("approver", true);
        return service.approve(draft.policyId(), draft.version(), draft.contentHash());
    }

    @Test
    void lifecycleFromDraftToApprovedAutonomy() {
        var draft = service.create(spec(RESOURCE));
        assertThat(draft.status()).isEqualTo(AutonomyPolicyStatus.DRAFT);
        assertThat(draft.contentHash()).isEqualTo(PolicyJson.sha256(PolicyJson.toCanonicalJson(spec(RESOURCE))));
        assertThat(service.getLevel(draft.policyId()).level()).isEqualTo(AutonomyLevel.PROPOSE_ONLY);

        // without an approved policy, nothing is evaluated
        assertThat(service.evaluate(proposal("5", "7"), true).decision()).isEqualTo(AutonomyDecision.ABSTAIN);

        // four eyes: the author cannot approve
        actAs("author", true);
        assertThatThrownBy(() -> service.approve(draft.policyId(), 1, draft.contentHash())).isInstanceOf(AutonomyPolicyForbiddenException.class);
        actAs("approver", true);
        var approved = service.approve(draft.policyId(), 1, draft.contentHash());
        assertThat(approved.status()).isEqualTo(AutonomyPolicyStatus.APPROVED);
        assertThat(approved.approvedBy()).isEqualTo("approver");

        // approved, but autonomy is still off
        var off = service.evaluate(proposal("5", "7"), false);
        assertThat(off.decision()).isEqualTo(AutonomyDecision.REQUIRE_HUMAN);

        service.setLevel(draft.policyId(), AutonomyLevel.ENVELOPE, "go");
        var on = service.evaluate(proposal("5", "7"), false);
        assertThat(on.decision()).isEqualTo(AutonomyDecision.AUTO_APPROVE);
        assertThat(on.approverRef()).isEqualTo("policy:" + draft.policyId() + "@1");
        verify(notifier, atLeastOnce()).notify(anyCollection(), any());

        assertThat(service.getAudit(draft.policyId())).extracting(a -> a.action()).containsSubsequence(
                AutonomyAuditAction.POLICY_CREATED, AutonomyAuditAction.POLICY_APPROVED,
                AutonomyAuditAction.ESCALATED, AutonomyAuditAction.LEVEL_CHANGED, AutonomyAuditAction.AUTO_APPROVED);
    }

    @Test
    void dryRunIsNotAudited() {
        var policy = createApprovedPolicy(RESOURCE);
        service.setLevel(policy.policyId(), AutonomyLevel.ENVELOPE, null);
        var before = service.getAudit(policy.policyId()).size();
        assertThat(service.evaluate(proposal("5", "7"), true).decision()).isEqualTo(AutonomyDecision.AUTO_APPROVE);
        assertThat(service.getAudit(policy.policyId())).hasSize(before);
    }

    @Test
    void newVersionSupersedesAndApprovedVersionIsImmutable() {
        var v1 = createApprovedPolicy(RESOURCE);
        actAs("author", false);
        var v2 = service.updateDraft(v1.policyId(), spec(RESOURCE, OTHER_RESOURCE));
        assertThat(v2.version()).isEqualTo(2);
        assertThat(service.getVersion(v1.policyId(), 1).contentHash()).isEqualTo(v1.contentHash());
        actAs("approver", true);
        service.approve(v1.policyId(), 2, v2.contentHash());
        assertThat(service.getVersion(v1.policyId(), 1).status()).isEqualTo(AutonomyPolicyStatus.SUPERSEDED);
        assertThat(service.getEffectivePolicy(OTHER_RESOURCE, null)).map(AutonomyPolicy::version).contains(2);
        assertThatThrownBy(() -> service.approve(v1.policyId(), 1, v1.contentHash())).isInstanceOf(AutonomyPolicyConflictException.class);
    }

    @Test
    void overlappingScopesAreRejected() {
        createApprovedPolicy(RESOURCE);
        actAs("author", false);
        var other = service.create(spec(RESOURCE));
        actAs("approver", true);
        assertThatThrownBy(() -> service.approve(other.policyId(), 1, other.contentHash())).isInstanceOf(AutonomyPolicyConflictException.class);
    }

    @Test
    void anybodyMayLowerButOnlyApproversMayRaise() {
        var policy = createApprovedPolicy(RESOURCE);
        actAs("someone", false);
        assertThatThrownBy(() -> service.setLevel(policy.policyId(), AutonomyLevel.ENVELOPE, null))
                .isInstanceOf(AutonomyPolicyForbiddenException.class);
        actAs("approver", true);
        service.setLevel(policy.policyId(), AutonomyLevel.ENVELOPE, null);
        actAs("someone", false);
        var killed = service.setLevel(policy.policyId(), AutonomyLevel.PROPOSE_ONLY, "kill switch");
        assertThat(killed.level()).isEqualTo(AutonomyLevel.PROPOSE_ONLY);
        assertThat(killed.changedBy()).isEqualTo("someone");
    }

    @Test
    void revokedPolicyNoLongerApplies() {
        var policy = createApprovedPolicy(RESOURCE);
        service.setLevel(policy.policyId(), AutonomyLevel.ENVELOPE, null);
        service.revoke(policy.policyId(), "incident");
        assertThat(service.evaluate(proposal("5", "7"), true).decision()).isEqualTo(AutonomyDecision.ABSTAIN);
    }

    @Test
    void overdueReviewSwitchesAutonomyOffOnce() {
        var policy = createApprovedPolicy(RESOURCE);
        service.setLevel(policy.policyId(), AutonomyLevel.ENVELOPE, null);
        var changeRequestId = UUID.randomUUID();
        history.overdue.add(new ChangeRequestHistory.OverdueReview(changeRequestId, policy.approverRef(),
                Instant.now().minusSeconds(60)));

        assertThat(service.processOverdueReviews()).isEqualTo(1);
        assertThat(service.getLevel(policy.policyId()).level()).isEqualTo(AutonomyLevel.PROPOSE_ONLY);
        assertThat(service.processOverdueReviews()).isZero();
    }

    @Test
    void invalidSpecIsRejected() {
        var invalid = new org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicySpec(
                "", null, null, null, null);
        assertThatThrownBy(() -> service.create(invalid)).isInstanceOf(AutonomyPolicyInvalidException.class)
                .hasMessageContaining("name").hasMessageContaining("scope").hasMessageContaining("envelope");
    }

    @Test
    void approverWhoEditedTheDraftCannotApproveAndChangedDraftIsNotApproved() {
        var draft = service.create(spec(RESOURCE));
        actAs("approver", true);
        var edited = service.updateDraft(draft.policyId(), spec(RESOURCE, OTHER_RESOURCE));
        assertThatThrownBy(() -> service.approve(draft.policyId(), 1, edited.contentHash()))
                .isInstanceOf(AutonomyPolicyForbiddenException.class);
        actAs("third", true);
        assertThatThrownBy(() -> service.approve(draft.policyId(), 1, draft.contentHash()))
                .isInstanceOf(AutonomyPolicyConflictException.class);
        assertThat(service.approve(draft.policyId(), 1, edited.contentHash()).status())
                .isEqualTo(AutonomyPolicyStatus.APPROVED);
    }

    @Test
    void agentsMayNotWritePolicies() {
        when(actor.isAgent()).thenReturn(true);
        assertThatThrownBy(() -> service.create(spec(RESOURCE))).isInstanceOf(AutonomyPolicyForbiddenException.class);
    }

    @Test
    void revokeSwitchesAutonomyOff() {
        var policy = createApprovedPolicy(RESOURCE);
        service.setLevel(policy.policyId(), AutonomyLevel.ENVELOPE, null);
        service.revoke(policy.policyId(), "incident");
        assertThat(service.getLevel(policy.policyId()).level()).isEqualTo(AutonomyLevel.PROPOSE_ONLY);
    }

    @Test
    void targetCoveredByTwoPoliciesNeedsAHuman() {
        var byResource = createApprovedPolicy(RESOURCE);
        actAs("author", false);
        var instance = UUID.randomUUID();
        var byInstance = service.create(new org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicySpec(
                "instance", null,
                new org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicySpec.Scope(
                        java.util.List.of(), java.util.List.of(instance)),
                spec(RESOURCE).envelope(), null));
        actAs("approver", true);
        service.approve(byInstance.policyId(), 1, byInstance.contentHash());
        service.setLevel(byResource.policyId(), AutonomyLevel.ENVELOPE, null);
        var proposal = new org.eclipse.slm.service_management.features.autonomy_policies.api.ChangeProposal(null, "UPDATE", RESOURCE,
                instance, 1, proposal("5", "7").changes(), proposal("5", "7").evidence());
        var result = service.evaluate(proposal, true);
        assertThat(result.decision()).isEqualTo(AutonomyDecision.REQUIRE_HUMAN);
        assertThat(result.reasons()).singleElement().asString().contains("covered by 2");
    }

    @Test
    void unrestrictedKeyIsRejected() {
        var envelope = new org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicySpec.Envelope(1, null,
                java.util.List.of(new org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicySpec
                        .AllowedChange("anything", null, null, null, null)),
                null, null, null);
        var invalid = new org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicySpec("x", null,
                spec(RESOURCE).scope(), envelope, null);
        assertThatThrownBy(() -> service.create(invalid)).isInstanceOf(AutonomyPolicyInvalidException.class)
                .hasMessageContaining("would allow any value");
    }

    @Test
    void onlyApproversMayRevoke() {
        var policy = createApprovedPolicy(RESOURCE);
        actAs("someone", false);
        assertThatThrownBy(() -> service.revoke(policy.policyId(), "x")).isInstanceOf(AutonomyPolicyForbiddenException.class);
    }

    @Test
    void rollbackIsNotAnAllowedAction() {
        var base = spec(RESOURCE).envelope();
        var envelope = new org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicySpec.Envelope(
                base.maxRiskClass(), java.util.List.of("ROLLBACK"), base.allowedChanges(), base.rateLimit(),
                base.requiredEvidence(), base.allowStacking());
        var invalid = new org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicySpec("x", null,
                spec(RESOURCE).scope(), envelope, null);
        assertThatThrownBy(() -> service.create(invalid)).isInstanceOf(AutonomyPolicyInvalidException.class)
                .hasMessageContaining("ROLLBACK");
    }

    @Test
    void globalKillSwitchStopsEveryPolicyAndOnlyAnAdminSwitchesItOnAgain() {
        var policy = createApprovedPolicy(RESOURCE);
        service.setLevel(policy.policyId(), AutonomyLevel.ENVELOPE, null);
        assertThat(service.getGlobalLevel().level()).isEqualTo(AutonomyLevel.ENVELOPE);
        assertThat(service.evaluate(proposal("5", "7"), true).decision()).isEqualTo(AutonomyDecision.AUTO_APPROVE);

        actAs("someone", false);
        var off = service.setGlobalLevel(AutonomyLevel.PROPOSE_ONLY, "incident");
        assertThat(off.changedBy()).isEqualTo("someone");
        var result = service.evaluate(proposal("5", "7"), true);
        assertThat(result.decision()).isEqualTo(AutonomyDecision.REQUIRE_HUMAN);
        assertThat(result.reasons()).containsExactly("Autonomy is switched off globally");
        // the level of the policy itself is untouched
        assertThat(service.getLevel(policy.policyId()).level()).isEqualTo(AutonomyLevel.ENVELOPE);

        assertThatThrownBy(() -> service.setGlobalLevel(AutonomyLevel.ENVELOPE, null))
                .isInstanceOf(AutonomyPolicyForbiddenException.class);
        // the global row is not a policy
        assertThatThrownBy(() -> service.setLevel(AutonomyPolicyService.GLOBAL_LEVEL_ID, AutonomyLevel.ENVELOPE, null))
                .isInstanceOf(org.eclipse.slm.service_management.features.autonomy_policies.api.exceptions.AutonomyPolicyNotFoundException.class);

        actAs("admin", true);
        service.setGlobalLevel(AutonomyLevel.ENVELOPE, "incident closed");
        assertThat(service.evaluate(proposal("5", "7"), true).decision()).isEqualTo(AutonomyDecision.AUTO_APPROVE);
        assertThat(service.getAudit(AutonomyPolicyService.GLOBAL_LEVEL_ID)).hasSize(2);
    }

    @Test
    void draftWrittenWithAnApiKeyIsApprovedByOnePerson() {
        // the key is not a second person: the approval stays the decision of one person (single-approval classes only)
        actAs("api-key:ci", false);
        var draft = service.create(spec(RESOURCE));
        actAs("approver", true);
        var approved = service.approve(draft.policyId(), draft.version(), draft.contentHash());
        assertThat(approved.approvedBy()).isEqualTo("approver");
    }

    @Test
    void agentsMayNotRevoke() {
        var policy = createApprovedPolicy(RESOURCE);
        actAs("agent", false);
        when(actor.isAgent()).thenReturn(true);
        assertThatThrownBy(() -> service.revoke(policy.policyId(), "x")).isInstanceOf(AutonomyPolicyForbiddenException.class);
    }

    @Test
    void globalLevelRowExistsFromTheStartSoEvaluationsLockIt() {
        assertThat(levels.existsById(AutonomyPolicyService.GLOBAL_LEVEL_ID)).isTrue();
        assertThat(service.getGlobalLevel().level()).isEqualTo(AutonomyLevel.ENVELOPE);
    }

    @Test
    void failedEvaluationDoesNotSpoilTheTransactionOfTheSubmission() {
        var policy = createApprovedPolicy(RESOURCE);
        var template = new org.springframework.transaction.support.TransactionTemplate(transactionManager);
        var invalid = new org.eclipse.slm.service_management.features.autonomy_policies.api.ChangeProposal(null, "UPDATE", null, null, 1, java.util.List.of(), java.util.List.of());
        // like ChangeRequestService.submit: the evaluator's exception is caught, the submission commits
        template.executeWithoutResult(status -> {
            assertThatThrownBy(() -> service.evaluateForChangeRequest(invalid))
                    .isInstanceOf(AutonomyPolicyInvalidException.class);
            assertThat(status.isRollbackOnly()).isFalse();
            assertThat(service.getCoveringPolicies(RESOURCE, null)).hasSize(1);
        });
        assertThat(service.getLevel(policy.policyId())).isNotNull();
    }

    @Test
    void coverageOfAServiceInstanceForDevices() {
        var instance = UUID.randomUUID();
        var otherInstance = UUID.randomUUID();
        var base = spec();
        var instanceSpec = new org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicySpec(
                base.name(), base.description(),
                new org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicySpec.Scope(
                        java.util.List.of(), java.util.List.of(instance)),
                base.envelope(), base.review());

        // only a draft: the latest version decides
        var draft = service.create(instanceSpec);
        assertThat(service.policyCoversServiceInstance(draft.policyId(), instance)).isTrue();
        assertThat(service.policyCoversServiceInstance(draft.policyId(), otherInstance)).isFalse();
        assertThat(service.versionCoversServiceInstance(draft.policyId(), 1, instance)).isTrue();
        assertThat(service.versionCoversServiceInstance(draft.policyId(), 2, instance)).isFalse();

        // approved; a new draft for another instance does not change the coverage of the approved version
        actAs("approver", true);
        service.approve(draft.policyId(), 1, draft.contentHash());
        actAs("author", false);
        var otherSpec = new org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicySpec(
                base.name(), base.description(),
                new org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicySpec.Scope(
                        java.util.List.of(), java.util.List.of(otherInstance)),
                base.envelope(), base.review());
        service.updateDraft(draft.policyId(), otherSpec);
        assertThat(service.policyCoversServiceInstance(draft.policyId(), instance)).isTrue();
        assertThat(service.policyCoversServiceInstance(draft.policyId(), otherInstance)).isFalse();
        assertThat(service.versionCoversServiceInstance(draft.policyId(), 2, otherInstance)).isTrue();
        assertThat(service.versionCoversServiceInstance(draft.policyId(), 2, instance)).isFalse();

        // unknown policy, an id of another kind (resource id given as instance id) and null never cover
        assertThat(service.policyCoversServiceInstance(UUID.randomUUID(), instance)).isFalse();
        var resourcePolicy = service.create(spec(OTHER_RESOURCE));
        assertThat(service.policyCoversServiceInstance(resourcePolicy.policyId(), OTHER_RESOURCE)).isFalse();
        assertThat(service.policyCoversServiceInstance(draft.policyId(), null)).isFalse();
    }

    @Test
    void levelLoweredByADeviceIsAuditedAndNotifiedLikeOneByAPerson() {
        var instance = UUID.randomUUID();
        var base = spec();
        var instanceSpec = new org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicySpec(
                base.name(), base.description(),
                new org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicySpec.Scope(
                        java.util.List.of(), java.util.List.of(instance)),
                base.envelope(), base.review());
        var draft = service.create(instanceSpec);
        actAs("approver", true);
        service.approve(draft.policyId(), 1, draft.contentHash());

        // a person switches autonomy on and off: reference for what a level change emits
        service.setLevel(draft.policyId(), AutonomyLevel.ENVELOPE, "on");
        actAs("person", false);
        service.setLevel(draft.policyId(), AutonomyLevel.PROPOSE_ONLY, "person stop");
        actAs("approver", true);
        service.setLevel(draft.policyId(), AutonomyLevel.ENVELOPE, "on again");
        org.mockito.Mockito.clearInvocations(notifier);

        // the device (actor id = client id of its instance, an agent) lowers it
        var deviceId = "slm-service-" + instance;
        actAs(deviceId, false);
        when(actor.isAgent()).thenReturn(true);
        var state = service.setLevel(draft.policyId(), AutonomyLevel.PROPOSE_ONLY, "guard stop");

        assertThat(state.level()).isEqualTo(AutonomyLevel.PROPOSE_ONLY);
        assertThat(state.changedBy()).isEqualTo(deviceId);
        var levelChanges = service.getAudit(draft.policyId()).stream()
                .filter(a -> a.action() == AutonomyAuditAction.LEVEL_CHANGED).toList();
        var byPerson = levelChanges.stream().filter(a -> "person".equals(a.actor())).findFirst().orElseThrow();
        var byDevice = levelChanges.stream().filter(a -> deviceId.equals(a.actor())).findFirst().orElseThrow();
        assertThat(byDevice.details()).isEqualTo("ENVELOPE -> PROPOSE_ONLY: guard stop");
        assertThat(byPerson.details()).isEqualTo("ENVELOPE -> PROPOSE_ONLY: person stop");
        var notification = org.mockito.ArgumentCaptor.forClass(AutonomyNotifier.AutonomyNotification.class);
        verify(notifier).notify(org.mockito.ArgumentMatchers.eq(java.util.List.of("user-1")), notification.capture());
        assertThat(notification.getValue().kind()).isEqualTo(AutonomyAuditAction.LEVEL_CHANGED);
        assertThat(notification.getValue().policyId()).isEqualTo(draft.policyId());

        // raising is refused for the device
        assertThatThrownBy(() -> service.setLevel(draft.policyId(), AutonomyLevel.ENVELOPE, null))
                .isInstanceOf(AutonomyPolicyForbiddenException.class);
    }

    @Test
    void dryRunKnowsTheSingleApprovalLimitAndTheGlobalLevel() {
        var policy = createApprovedPolicy(RESOURCE);
        service.setLevel(policy.policyId(), AutonomyLevel.ENVELOPE, null);
        history.requiredApprovals.put(1, 2);
        var result = service.evaluate(proposal("5", "7").asDryRun(), true);
        assertThat(result.decision()).isEqualTo(AutonomyDecision.REQUIRE_HUMAN);
        assertThat(result.reasons()).anyMatch(r -> r.contains("needs 2 approvals"));
        history.requiredApprovals.put(1, 1);
        service.setGlobalLevel(AutonomyLevel.PROPOSE_ONLY, "test");
        assertThat(service.evaluate(proposal("5", "7").asDryRun(), true).reasons())
                .containsExactly("Autonomy is switched off globally");
    }

    @Test
    void automaticApprovalNoLongerHoldsAfterAKillSwitchOrRevoke() {
        var policy = createApprovedPolicy(RESOURCE);
        var id = policy.policyId();
        // still at PROPOSE_ONLY: an approval made before cannot hold
        assertThat(service.approvalNoLongerHolds(id, 1)).hasValueSatisfying(r -> assertThat(r).contains("switched off"));
        service.setLevel(id, AutonomyLevel.ENVELOPE, null);
        assertThat(service.approvalNoLongerHolds(id, 1)).isEmpty();

        service.setGlobalLevel(AutonomyLevel.PROPOSE_ONLY, "incident");
        assertThat(service.approvalNoLongerHolds(id, 1)).hasValueSatisfying(r -> assertThat(r).contains("globally"));
        service.setGlobalLevel(AutonomyLevel.ENVELOPE, "over");
        assertThat(service.approvalNoLongerHolds(id, 1)).isEmpty();

        assertThat(service.approvalNoLongerHolds(id, 7)).hasValueSatisfying(r -> assertThat(r).contains("revoked"));
        service.revoke(id, "wrong");
        assertThat(service.approvalNoLongerHolds(id, 1)).hasValueSatisfying(r -> assertThat(r).contains("revoked"));
    }

    // ---------------------------------------------------------------- scope by service offering

    private static final UUID OFFERING = UUID.fromString("44444444-4444-4444-4444-444444444444");
    private static final UUID OTHER_OFFERING = UUID.fromString("55555555-5555-5555-5555-555555555555");

    private static org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicySpec scoped(
            java.util.List<UUID> resources, java.util.List<UUID> instances, java.util.List<UUID> offerings) {
        return ScopeTest.withScope(new org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicySpec.Scope(
                resources, instances, offerings));
    }

    private AutonomyPolicy approve(org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicySpec spec,
                                   boolean autonomyOn) {
        actAs("author", false);
        var draft = service.create(spec);
        actAs("approver", true);
        var approved = service.approve(draft.policyId(), draft.version(), draft.contentHash());
        if (autonomyOn) {
            service.setLevel(approved.policyId(), AutonomyLevel.ENVELOPE, null);
        }
        return approved;
    }

    private static org.eclipse.slm.service_management.features.autonomy_policies.api.ChangeProposal onInstance(UUID instance) {
        var base = proposal("5", "7");
        return base.withTarget(null, instance, null);
    }

    @Test
    void instanceIsCoveredViaItsOffering() {
        var instance = UUID.randomUUID();
        instanceTargets.add(instance, OTHER_RESOURCE, OFFERING);
        var policy = approve(scoped(null, null, java.util.List.of(OFFERING)), true);

        assertThat(service.getCoveringPolicies(null, instance)).extracting(AutonomyPolicy::policyId)
                .containsExactly(policy.policyId());
        assertThat(service.getEffectivePolicy(null, instance)).map(AutonomyPolicy::policyId).contains(policy.policyId());
        // dry run with the instance only: the offering is resolved
        var result = service.evaluate(onInstance(instance).asDryRun(), true);
        assertThat(result.decision()).isEqualTo(AutonomyDecision.AUTO_APPROVE);
        assertThat(result.policyId()).isEqualTo(policy.policyId());
        // a deployment of the offering (no instance yet) is covered by the offering it names
        assertThat(service.getCoveringPolicies(RESOURCE, null, OFFERING)).hasSize(1);
        // an instance of another offering is not
        var other = UUID.randomUUID();
        instanceTargets.add(other, OTHER_RESOURCE, OTHER_OFFERING);
        assertThat(service.getCoveringPolicies(null, other)).isEmpty();
        assertThat(service.evaluate(onInstance(other).asDryRun(), true).decision()).isEqualTo(AutonomyDecision.ABSTAIN);
    }

    @Test
    void instanceIsCoveredViaItsResourceAlsoWhenOnlyTheInstanceIsGiven() {
        var instance = UUID.randomUUID();
        instanceTargets.add(instance, OTHER_RESOURCE, OFFERING);
        var policy = approve(spec(OTHER_RESOURCE), true);

        var result = service.evaluate(onInstance(instance).asDryRun(), true);
        assertThat(result.decision()).isEqualTo(AutonomyDecision.AUTO_APPROVE);
        assertThat(result.policyId()).isEqualTo(policy.policyId());
        // the rate limit still counts per resource and instance, never per offering
        assertThat(history.askedTargetIds).isNotEmpty()
                .allSatisfy(ids -> assertThat(ids).containsExactly(OTHER_RESOURCE, instance));
    }

    @Test
    void changeRequestEvaluationUsesTheOfferingOfTheTarget() {
        var instance = UUID.randomUUID();
        instanceTargets.add(instance, OTHER_RESOURCE, OFFERING);
        var policy = approve(scoped(null, null, java.util.List.of(OFFERING)), true);

        var result = service.evaluateForChangeRequest(proposal("5", "7").withTarget(OTHER_RESOURCE, instance, null));
        assertThat(result.decision()).isEqualTo(AutonomyDecision.AUTO_APPROVE);
        assertThat(result.policyId()).isEqualTo(policy.policyId());
    }

    @Test
    void sameOfferingInTwoPoliciesIsRejectedOnApproval() {
        approve(scoped(null, null, java.util.List.of(OFFERING)), false);
        actAs("author", false);
        var second = service.create(scoped(null, null, java.util.List.of(OTHER_OFFERING, OFFERING)));
        actAs("approver", true);
        assertThatThrownBy(() -> service.approve(second.policyId(), 1, second.contentHash()))
                .isInstanceOf(AutonomyPolicyConflictException.class);
    }

    @Test
    void instanceCoveredByAnOfferingPolicyAndAnInstancePolicyNeedsAHuman() {
        var instance = UUID.randomUUID();
        instanceTargets.add(instance, OTHER_RESOURCE, OFFERING);
        // different kinds are not compared on approval: both can be approved
        approve(scoped(null, null, java.util.List.of(OFFERING)), true);
        approve(scoped(null, java.util.List.of(instance), null), true);

        var result = service.evaluate(onInstance(instance).asDryRun(), true);
        assertThat(result.decision()).isEqualTo(AutonomyDecision.REQUIRE_HUMAN);
        assertThat(result.reasons()).singleElement().asString().contains("covered by 2");
        assertThat(service.getEffectivePolicy(null, instance)).isEmpty();
        var onChangeRequest = service.evaluateForChangeRequest(proposal("5", "7").withTarget(OTHER_RESOURCE, instance, OFFERING));
        assertThat(onChangeRequest.decision()).isEqualTo(AutonomyDecision.REQUIRE_HUMAN);
    }

    @Test
    void deviceSeesPoliciesScopedToItsOfferingOrResourceButNotToAnotherOffering() {
        var instance = UUID.randomUUID();
        instanceTargets.add(instance, OTHER_RESOURCE, OFFERING);
        var byOffering = approve(scoped(null, null, java.util.List.of(OFFERING)), false);
        var byResource = approve(spec(OTHER_RESOURCE), false);
        var byOtherOffering = approve(scoped(null, null, java.util.List.of(OTHER_OFFERING)), false);

        assertThat(service.policyCoversServiceInstance(byOffering.policyId(), instance)).isTrue();
        assertThat(service.versionCoversServiceInstance(byResource.policyId(), 1, instance)).isTrue();
        assertThat(service.policyCoversServiceInstance(byOtherOffering.policyId(), instance)).isFalse();

        var context = org.springframework.security.core.context.SecurityContextHolder.getContext();
        context.setAuthentication(DeviceTokens.device(instance));
        try {
            org.assertj.core.api.Assertions.assertThatCode(() -> {
                deviceAccess.checkReadVersion(byOffering.policyId(), 1);
                deviceAccess.checkReadLevel(byOffering.policyId());
                deviceAccess.checkReadVersion(byResource.policyId(), 1);
                deviceAccess.checkSetLevel(byResource.policyId(), AutonomyLevel.PROPOSE_ONLY);
                deviceAccess.checkReadEffective(null, instance);
            }).doesNotThrowAnyException();
            assertThatThrownBy(() -> deviceAccess.checkReadVersion(byOtherOffering.policyId(), 1))
                    .isInstanceOf(AutonomyPolicyForbiddenException.class);
            assertThatThrownBy(() -> deviceAccess.checkReadLevel(byOtherOffering.policyId()))
                    .isInstanceOf(AutonomyPolicyForbiddenException.class);
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }
        // two policies (offering and resource) cover the instance: no effective policy for the device either
        assertThat(service.getEffectivePolicy(null, instance)).isEmpty();
    }

    // ---------------------------------------------------------------- rollouts

    private static final UUID V1 = UUID.fromString("66666666-6666-6666-6666-666666666666");
    private static final UUID V2 = UUID.fromString("77777777-7777-7777-7777-777777777777");
    private static final UUID V3 = UUID.fromString("88888888-8888-8888-8888-888888888888");

    /** As a rollout change request is resolved: no single target, its offering, all targets affected. */
    private static org.eclipse.slm.service_management.features.change_requests.api.ChangeRequest rolloutChangeRequest(
            UUID offering, java.util.List<UUID> resources, java.util.List<UUID> instances, int riskClass,
            boolean withEvidence) {
        var now = Instant.now();
        return new org.eclipse.slm.service_management.features.change_requests.api.ChangeRequest(UUID.randomUUID(),
                "rollout", null, null,
                org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestAction.ROLLOUT, null,
                null, null, UUID.randomUUID().toString(), resources, instances, null, offering, null, V2,
                java.util.List.of(), riskClass, 1, null, null, null, null, null, null,
                // as derived by the change requests for a rollout: the target version, without a from version
                java.util.List.of(new org.eclipse.slm.service_management.features.change_requests.api.Change(
                        "version", null, V2.toString(),
                        org.eclipse.slm.service_management.features.change_requests.api.RecordedBy.SLM)),
                withEvidence ? java.util.List.of(new org.eclipse.slm.service_management.features.change_requests.api.Evidence(
                        "TWIN_TEST",
                        org.eclipse.slm.service_management.features.change_requests.api.EvidenceStatus.PASSED, "job",
                        null, org.eclipse.slm.service_management.features.change_requests.api.RecordedBy.SLM))
                        : java.util.List.of(),
                java.util.List.of(), java.util.List.of(), java.util.List.of(), null, null, null, null,
                org.eclipse.slm.service_management.features.change_requests.api.ReviewStatus.NOT_REQUIRED, null, false,
                now, now, now, null, java.util.List.of());
    }

    private static org.eclipse.slm.service_management.features.change_requests.api.ChangeRequest rolloutChangeRequest(
            UUID offering, java.util.List<UUID> resources, java.util.List<UUID> instances) {
        return rolloutChangeRequest(offering, resources, instances, 1, true);
    }

    /** Offering policy allowing UPDATE and ROLLOUT to version V2, with the given maxTargets (null: absent). */
    private static org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicySpec rolloutPolicy(
            Integer maxTargets) {
        var spec = scoped(null, null, java.util.List.of(OFFERING));
        var e = spec.envelope();
        var allowed = new java.util.ArrayList<>(e.allowedChanges());
        allowed.add(new org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicySpec.AllowedChange(
                "version", null, null, null, java.util.List.of(V2.toString())));
        return new org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicySpec(spec.name(),
                spec.description(), spec.scope(),
                new org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicySpec.Envelope(
                        e.maxRiskClass(), java.util.List.of("UPDATE", "ROLLOUT"), allowed, e.rateLimit(),
                        e.requiredEvidence(), e.allowStacking(), maxTargets),
                spec.review());
    }

    private void rolloutDoes(org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestAction action,
                             UUID toVersion, UUID[]... instanceAndResource) {
        rolloutHandler.perTargetChanges = new org.eclipse.slm.service_management.features.change_requests.api.spi
                .ChangeRequestActionHandler.PerTargetChanges(action, java.util.Arrays.stream(instanceAndResource)
                .map(t -> new org.eclipse.slm.service_management.features.change_requests.api.spi
                        .ChangeRequestActionHandler.TargetChange(t[0], t[1], OFFERING, V1, toVersion))
                .toList());
    }

    private static final org.eclipse.slm.service_management.features.change_requests.api.RiskClass ONE_APPROVAL =
            new org.eclipse.slm.service_management.features.change_requests.api.RiskClass(1, "param", null, 1,
                    java.util.Set.of(), java.util.Set.of(), true, false);

    private java.util.List<String> reasons(
            org.eclipse.slm.service_management.features.change_requests.api.spi.ApprovalEvaluation result) {
        assertThat(result).isInstanceOf(
                org.eclipse.slm.service_management.features.change_requests.api.spi.ApprovalEvaluation.RequireHuman.class);
        return ((org.eclipse.slm.service_management.features.change_requests.api.spi.ApprovalEvaluation.RequireHuman)
                result).reasons();
    }

    private org.eclipse.slm.service_management.features.change_requests.api.spi.ApprovalEvaluation evaluateRollout(
            UUID i1, UUID i2) {
        return approvalEvaluator.evaluate(rolloutChangeRequest(OFFERING,
                java.util.List.of(RESOURCE, OTHER_RESOURCE), java.util.List.of(i1, i2)), ONE_APPROVAL);
    }

    @Test
    void rolloutWithinTheEnvelopeOfItsOfferingPolicyIsApprovedTargetByTarget() {
        var i1 = UUID.randomUUID();
        var i2 = UUID.randomUUID();
        instanceTargets.add(i1, RESOURCE, OFFERING);
        instanceTargets.add(i2, OTHER_RESOURCE, OFFERING);
        var policy = approve(rolloutPolicy(2), true);
        rolloutDoes(org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestAction.UPDATE, V2,
                new UUID[]{i1, RESOURCE}, new UUID[]{i2, OTHER_RESOURCE});

        var result = evaluateRollout(i1, i2);

        assertThat(result).isInstanceOfSatisfying(
                org.eclipse.slm.service_management.features.change_requests.api.spi.ApprovalEvaluation.AutoApprove.class,
                approve -> assertThat(approve.approverRef()).isEqualTo(policy.approverRef()));
        // rate limit and stacking per target, as for single changes
        assertThat(history.askedTargetIds).contains(java.util.List.of(RESOURCE, i1), java.util.List.of(OTHER_RESOURCE, i2));
    }

    @Test
    void rolloutsAreOptInByMaxTargets() {
        var i1 = UUID.randomUUID();
        var i2 = UUID.randomUUID();
        instanceTargets.add(i1, RESOURCE, OFFERING);
        instanceTargets.add(i2, OTHER_RESOURCE, OFFERING);
        rolloutDoes(org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestAction.UPDATE, V2,
                new UUID[]{i1, RESOURCE}, new UUID[]{i2, OTHER_RESOURCE});
        approve(rolloutPolicy(null), true);

        assertThat(reasons(evaluateRollout(i1, i2))).singleElement().asString().contains("sets no maxTargets");
    }

    @Test
    void rolloutWithMoreTargetsThanMaxTargetsNeedsAHuman() {
        var i1 = UUID.randomUUID();
        var i2 = UUID.randomUUID();
        instanceTargets.add(i1, RESOURCE, OFFERING);
        instanceTargets.add(i2, OTHER_RESOURCE, OFFERING);
        rolloutDoes(org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestAction.UPDATE, V2,
                new UUID[]{i1, RESOURCE}, new UUID[]{i2, OTHER_RESOURCE});
        approve(rolloutPolicy(1), true);

        assertThat(reasons(evaluateRollout(i1, i2))).singleElement().asString()
                .contains("2 targets, more than maxTargets 1");
    }

    @Test
    void maxTargetsKeepsTheHashOfPoliciesWithoutItAndMustBePositive() {
        var withoutField = rolloutPolicy(null);
        assertThat(PolicyJson.toCanonicalJson(withoutField)).doesNotContain("maxTargets");
        assertThat(PolicyJson.toCanonicalJson(rolloutPolicy(3))).contains("\"maxTargets\":3");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.create(rolloutPolicy(0)))
                .hasMessageContaining("maxTargets must be >= 1");
    }

    @Test
    void rolloutBackToAVersionIsARollbackPerTargetAndNeverApprovedByAPolicy() {
        var i1 = UUID.randomUUID();
        var i2 = UUID.randomUUID();
        instanceTargets.add(i1, RESOURCE, OFFERING);
        instanceTargets.add(i2, OTHER_RESOURCE, OFFERING);
        approve(rolloutPolicy(5), true);
        rolloutDoes(org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestAction.ROLLBACK, V2,
                new UUID[]{i1, RESOURCE}, new UUID[]{i2, OTHER_RESOURCE});

        assertThat(reasons(evaluateRollout(i1, i2))).hasSize(2)
                .allSatisfy(r -> assertThat(r).contains("Action ROLLBACK is not allowed"));
    }

    @Test
    void everyTargetsVersionMustBeAllowed() {
        var i1 = UUID.randomUUID();
        var i2 = UUID.randomUUID();
        instanceTargets.add(i1, RESOURCE, OFFERING);
        instanceTargets.add(i2, OTHER_RESOURCE, OFFERING);
        approve(rolloutPolicy(5), true);
        rolloutDoes(org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestAction.UPDATE, V3,
                new UUID[]{i1, RESOURCE}, new UUID[]{i2, OTHER_RESOURCE});

        assertThat(reasons(evaluateRollout(i1, i2))).hasSize(2)
                .allSatisfy(r -> assertThat(r).contains("version").contains(V3.toString()));
    }

    @Test
    void riskClassAndEvidenceOfTheRolloutApplyToEveryTarget() {
        var i1 = UUID.randomUUID();
        instanceTargets.add(i1, RESOURCE, OFFERING);
        approve(rolloutPolicy(5), true);
        rolloutDoes(org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestAction.UPDATE, V2,
                new UUID[]{i1, RESOURCE});

        var tooRisky = approvalEvaluator.evaluate(rolloutChangeRequest(OFFERING, java.util.List.of(RESOURCE),
                java.util.List.of(i1), 2, true), ONE_APPROVAL);
        assertThat(reasons(tooRisky)).singleElement().asString().contains("Risk class 2 exceeds the maximum 1");

        var withoutEvidence = approvalEvaluator.evaluate(rolloutChangeRequest(OFFERING, java.util.List.of(RESOURCE),
                java.util.List.of(i1), 1, false), ONE_APPROVAL);
        assertThat(reasons(withoutEvidence)).singleElement().asString().contains("Required evidence missing: TWIN_TEST");
    }

    @Test
    void rolloutWithATargetCoveredByAnotherPolicyNeedsAHuman() {
        var i1 = UUID.randomUUID();
        var i2 = UUID.randomUUID();
        instanceTargets.add(i1, RESOURCE, OFFERING);
        instanceTargets.add(i2, OTHER_RESOURCE, OFFERING);
        approve(rolloutPolicy(2), true);
        approve(spec(OTHER_RESOURCE), true);
        rolloutDoes(org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestAction.UPDATE, V2,
                new UUID[]{i1, RESOURCE}, new UUID[]{i2, OTHER_RESOURCE});

        assertThat(reasons(evaluateRollout(i1, i2))).singleElement().asString()
                .contains("not covered by the policy alone").contains(OTHER_RESOURCE.toString()).contains(i2.toString());
    }
}
