package org.eclipse.slm.service_management.features.autonomy_policies.impl;

import org.eclipse.slm.service_management.features.change_requests.api.ReviewStatus;
import org.eclipse.slm.service_management.features.change_requests.api.RequesterType;
import org.eclipse.slm.service_management.features.change_requests.api.Requester;
import org.eclipse.slm.service_management.features.change_requests.api.RecordedBy;
import org.eclipse.slm.service_management.features.change_requests.api.EvidenceStatus;
import org.eclipse.slm.service_management.features.change_requests.api.Evidence;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestAction;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequest;
import org.eclipse.slm.service_management.features.change_requests.api.Change;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ApprovalEvaluation;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicySpec;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyAuditAction;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyDecision;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyLevel;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicy;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicySpec;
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
import java.util.List;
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
        MovableClock clock() {
            return new MovableClock();
        }

        @Bean
        FakeServiceInstanceTargets serviceInstanceTargets() {
            return new FakeServiceInstanceTargets();
        }

        @Bean
        FakeVersionContentHash versionContentHash() {
            return new FakeVersionContentHash();
        }

        @Bean
        FakeRolloutActionHandler rolloutActionHandler() {
            return new FakeRolloutActionHandler();
        }
    }

    @Autowired
    private FakeRolloutActionHandler rolloutHandler;

    @Autowired
    private FakeVersionContentHash versionHashes;

    @Autowired
    private AutonomyPolicyService service;

    @Autowired
    private FakeChangeRequestHistory history;

    @Autowired
    private MovableClock clock;

    @Autowired
    private FakeServiceInstanceTargets instanceTargets;

    @Autowired
    private DevicePolicyAccess deviceAccess;

    @Autowired
    private org.eclipse.slm.service_management.features.autonomy_policies.impl.changerequests.AutonomyApprovalPolicyEvaluator
            approvalEvaluator;

    @Autowired
    private org.eclipse.slm.service_management.features.autonomy_policies.impl.persistence.AutonomyPolicyVersionJpaRepository
            policyVersions;

    @MockitoBean
    private CurrentActor actor;

    @Autowired
    private org.eclipse.slm.service_management.features.autonomy_policies.impl.persistence.AutonomyLevelJpaRepository levels;

    @Autowired
    private org.springframework.transaction.PlatformTransactionManager transactionManager;

    @MockitoBean
    private AutonomyNotifier notifier;

    @MockitoBean
    private org.eclipse.slm.common.keycloak.config.KeycloakAdminClient keycloakAdminClient;

    @BeforeEach
    void setUp() {
        history.autoApproved = 0;
        history.unreviewed = false;
        history.overdue.clear();
        history.requiredApprovals.clear();
        history.askedTargetIds.clear();
        instanceTargets.instances.clear();
        rolloutHandler.perTargetChanges = null;
        versionHashes.hashes.clear();
        versionHashes.hashes.put(V2, "content-2");
        clock.offset = java.time.Duration.ZERO;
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
        assertThat(on.contentHash()).isEqualTo(draft.contentHash());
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

    /** Approver of the risk class without the admin role, who may read the given resources and all instances on them. */
    private void actAsApproverOf(UUID... readableResources) {
        actAs("class-approver", true);
        when(actor.isAdminPerson()).thenReturn(false);
        when(actor.mayReadTargets(anyCollection(), anyCollection())).thenAnswer(
                call -> List.of(readableResources).containsAll(call.<java.util.Collection<UUID>>getArgument(0)));
    }

    @Test
    void approverOfTheClassDecidesOnlyOnPoliciesOfReadableTargets() {
        var draft = service.create(spec(RESOURCE, OTHER_RESOURCE));
        actAsApproverOf(RESOURCE);
        assertThatThrownBy(() -> service.approve(draft.policyId(), 1, draft.contentHash()))
                .isInstanceOf(AutonomyPolicyForbiddenException.class).hasMessageContaining("read access")
                .hasMessageNotContaining(OTHER_RESOURCE.toString());
        actAsApproverOf(RESOURCE, OTHER_RESOURCE);
        service.approve(draft.policyId(), 1, draft.contentHash());

        actAsApproverOf(RESOURCE);
        assertThatThrownBy(() -> service.setLevel(draft.policyId(), AutonomyLevel.ENVELOPE, null))
                .isInstanceOf(AutonomyPolicyForbiddenException.class);
        assertThatThrownBy(() -> service.revoke(draft.policyId(), null))
                .isInstanceOf(AutonomyPolicyForbiddenException.class);
        actAsApproverOf(RESOURCE, OTHER_RESOURCE);
        service.setLevel(draft.policyId(), AutonomyLevel.ENVELOPE, null);

        // the safe direction stays open to everybody
        actAsApproverOf();
        assertThat(service.setLevel(draft.policyId(), AutonomyLevel.PROPOSE_ONLY, null).level())
                .isEqualTo(AutonomyLevel.PROPOSE_ONLY);
    }

    @Test
    void instancesCountWithTheirResourceAndOfferingsNeedAnAdmin() {
        var envelope = spec(RESOURCE).envelope();
        var instance = UUID.randomUUID();
        var byInstance = service.create(new AutonomyPolicySpec("instance", null,
                new AutonomyPolicySpec.Scope(null, List.of(instance)), envelope, null));
        // unknown instance: closed
        actAsApproverOf(RESOURCE);
        assertThatThrownBy(() -> service.approve(byInstance.policyId(), 1, byInstance.contentHash()))
                .isInstanceOf(AutonomyPolicyForbiddenException.class);
        instanceTargets.add(instance, OTHER_RESOURCE, UUID.randomUUID());
        assertThatThrownBy(() -> service.approve(byInstance.policyId(), 1, byInstance.contentHash()))
                .isInstanceOf(AutonomyPolicyForbiddenException.class);
        actAsApproverOf(OTHER_RESOURCE);
        service.approve(byInstance.policyId(), 1, byInstance.contentHash());

        actAs("author", false);
        var byOffering = service.create(new AutonomyPolicySpec("offering", null,
                new AutonomyPolicySpec.Scope(null, null, List.of(UUID.randomUUID())), envelope, null));
        actAsApproverOf(RESOURCE, OTHER_RESOURCE);
        assertThatThrownBy(() -> service.approve(byOffering.policyId(), 1, byOffering.contentHash()))
                .isInstanceOf(AutonomyPolicyForbiddenException.class).hasMessageContaining("service offerings");
        actAs("admin", true);
        assertThat(service.approve(byOffering.policyId(), 1, byOffering.contentHash()).status())
                .isEqualTo(AutonomyPolicyStatus.APPROVED);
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
    void openOverdueReviewIsRemindedOfDailyWithoutLoweringAgain() {
        var policy = createApprovedPolicy(RESOURCE);
        service.setLevel(policy.policyId(), AutonomyLevel.ENVELOPE, null);
        history.overdue.add(new ChangeRequestHistory.OverdueReview(UUID.randomUUID(), policy.approverRef(),
                Instant.now().minusSeconds(60)));
        assertThat(service.processOverdueReviews()).isEqualTo(1);
        // raised again on purpose while the review is still open
        service.setLevel(policy.policyId(), AutonomyLevel.ENVELOPE, "checked on site");
        org.mockito.Mockito.clearInvocations(notifier);

        clock.offset = java.time.Duration.ofHours(23);
        assertThat(service.processOverdueReviews()).isZero();

        clock.offset = java.time.Duration.ofHours(25);
        assertThat(service.processOverdueReviews()).isEqualTo(1);
        assertThat(service.processOverdueReviews()).isZero();
        verify(notifier).notify(anyCollection(), org.mockito.ArgumentMatchers.argThat(
                n -> n.kind() == AutonomyAuditAction.REVIEW_OVERDUE && n.message().startsWith("Reminder")));
        assertThat(service.getLevel(policy.policyId()).level()).isEqualTo(AutonomyLevel.ENVELOPE);

        // the interval starts again with every reminder and ends with the review
        clock.offset = java.time.Duration.ofHours(50);
        assertThat(service.processOverdueReviews()).isEqualTo(1);
        history.overdue.clear();
        clock.offset = java.time.Duration.ofHours(80);
        assertThat(service.processOverdueReviews()).isZero();
        assertThat(service.getAudit(policy.policyId())).filteredOn(a -> a.action() == AutonomyAuditAction.REVIEW_OVERDUE)
                .hasSize(3);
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
        when(keycloakAdminClient.getUserIdsAssignedToRole("slm-admin")).thenReturn(List.of("admin-1", "user-1"));
        var policy = createApprovedPolicy(RESOURCE);
        service.setLevel(policy.policyId(), AutonomyLevel.ENVELOPE, null);
        assertThat(service.getGlobalLevel().level()).isEqualTo(AutonomyLevel.ENVELOPE);
        assertThat(service.evaluate(proposal("5", "7"), true).decision()).isEqualTo(AutonomyDecision.AUTO_APPROVE);

        actAs("someone", false);
        var off = service.setGlobalLevel(AutonomyLevel.PROPOSE_ONLY, "incident");
        assertThat(off.changedBy()).isEqualTo("someone");
        // the global row has no spec: the SLM admins and the reviewers of the approved policies are informed
        verify(notifier).notify(org.mockito.ArgumentMatchers.eq(List.of("admin-1", "user-1")), org.mockito.ArgumentMatchers.argThat(
                n -> n.policyId().equals(AutonomyPolicyService.GLOBAL_LEVEL_ID)
                        && n.kind() == AutonomyAuditAction.LEVEL_CHANGED && n.message().contains("someone")));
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
                deviceAccess.checkReadLevel(byResource.policyId());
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

    /** An update of one option as the change requests hand it over: derived change, evidence recorded by the SLM. */
    private static ChangeRequest optionUpdate(String oldValue, String newValue, EvidenceStatus status, RecordedBy evidenceBy) {
        var now = Instant.now();
        return new ChangeRequest(UUID.randomUUID(), "tune", null, null, ChangeRequestAction.UPDATE, null, RESOURCE, null,
                null, java.util.List.of(RESOURCE), java.util.List.of(), null, null, null, null, java.util.List.of(), 1, 1,
                new Requester("agent", "agent", RequesterType.AGENT), null, null, null, null, null,
                java.util.List.of(new Change("option.app|LIMIT", oldValue, newValue, RecordedBy.SLM)),
                java.util.List.of(new Evidence("POST_DEPLOYMENT_CHECK", status, "service-order:1", null, evidenceBy)),
                java.util.List.of(), java.util.List.of(), java.util.List.of(), null, null, null, null,
                ReviewStatus.NOT_REQUIRED, null, false, now, now, now, null, java.util.List.of());
    }

    @Test
    void optionStepWithACheckRecordedByTheSlmIsApprovedAutomatically() {
        var spec = spec(RESOURCE);
        var policy = approve(new AutonomyPolicySpec("tuning", null, spec.scope(),
                new AutonomyPolicySpec.Envelope(1, null,
                        java.util.List.of(new AutonomyPolicySpec.AllowedChange("option.app|LIMIT", null, null, 2.0, null)),
                        null, java.util.List.of(new AutonomyPolicySpec.RequiredEvidence("POST_DEPLOYMENT_CHECK", "PASSED", null)),
                        null), spec.review()), true);

        assertThat(approvalEvaluator.evaluate(optionUpdate("5", "7", EvidenceStatus.PASSED, RecordedBy.SLM), ONE_APPROVAL))
                .isInstanceOfSatisfying(ApprovalEvaluation.AutoApprove.class,
                        a -> assertThat(a.approverRef()).isEqualTo(policy.approverRef()));
        // step too large, old value unknown, check failed, or only claimed by the requester: a person decides
        for (var escalated : java.util.List.of(optionUpdate("5", "8", EvidenceStatus.PASSED, RecordedBy.SLM),
                optionUpdate(null, "7", EvidenceStatus.PASSED, RecordedBy.SLM),
                optionUpdate("5", "7", EvidenceStatus.FAILED, RecordedBy.SLM),
                optionUpdate("5", "7", EvidenceStatus.PASSED, RecordedBy.REQUESTER))) {
            assertThat(approvalEvaluator.evaluate(escalated, ONE_APPROVAL))
                    .isInstanceOfSatisfying(ApprovalEvaluation.RequireHuman.class,
                            r -> assertThat(r.reasons()).hasSize(1));
        }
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

    /** maxChanges is the number of changes of a resource, also when one rollout makes them. */
    @Test
    void rateLimitCountsTheTargetsOfTheRolloutOnTheSameResource() {
        var i1 = UUID.randomUUID();
        var i2 = UUID.randomUUID();
        instanceTargets.add(i1, RESOURCE, OFFERING);
        instanceTargets.add(i2, RESOURCE, OFFERING);
        approve(rolloutPolicy(5), true);
        rolloutDoes(ChangeRequestAction.UPDATE, V2, new UUID[]{i1, RESOURCE}, new UUID[]{i2, RESOURCE});

        // the policy allows two changes per window and resource
        assertThat(evaluateRollout(i1, i2)).isInstanceOf(ApprovalEvaluation.AutoApprove.class);
        history.autoApproved = 1;
        assertThat(reasons(evaluateRollout(i1, i2))).singleElement().asString()
                .contains(i2.toString()).contains("Rate limit reached: 2").contains("same resource");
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

    // ---------------------------------------------------------------- content of the listed versions

    private static AutonomyPolicySpec versionPolicy(UUID... versions) {
        return new AutonomyPolicySpec("Updates", null, new AutonomyPolicySpec.Scope(List.of(RESOURCE), List.of()),
                new AutonomyPolicySpec.Envelope(1, List.of("UPDATE", "DEPLOY"), List.of(
                        new AutonomyPolicySpec.AllowedChange("version", null, null, null,
                                java.util.Arrays.stream(versions).map(UUID::toString).toList())),
                        null, List.of(), null), null);
    }

    private static org.eclipse.slm.service_management.features.autonomy_policies.api.ChangeProposal versionChange(
            String action, UUID from, UUID to) {
        return new org.eclipse.slm.service_management.features.autonomy_policies.api.ChangeProposal(UUID.randomUUID(),
                action, RESOURCE, null, 1, List.of(
                new org.eclipse.slm.service_management.features.autonomy_policies.api.ChangeProposal.Change("version",
                        from == null ? null : from.toString(), to.toString(), "SLM")), List.of());
    }

    @Test
    void listedVersionIsApprovedOnlyWithTheContentThePolicyWasApprovedWith() {
        approve(versionPolicy(V2), true);
        for (var change : List.of(versionChange("UPDATE", V1, V2), versionChange("DEPLOY", null, V2))) {
            versionHashes.hashes.put(V2, "content-2");
            assertThat(service.evaluate(change, true).decision()).isEqualTo(AutonomyDecision.AUTO_APPROVE);

            versionHashes.hashes.put(V2, "changed by an agent");
            var changed = service.evaluate(change, true);
            assertThat(changed.decision()).isEqualTo(AutonomyDecision.REQUIRE_HUMAN);
            assertThat(changed.approverRef()).isNull();
            assertThat(changed.reasons()).singleElement().asString()
                    .contains(V2.toString()).contains("has changed since the policy was approved");

            versionHashes.hashes.remove(V2);
            assertThat(service.evaluate(change, true).decision()).isEqualTo(AutonomyDecision.REQUIRE_HUMAN);
        }
    }

    @Test
    void versionCreatedAfterThePolicyNeedsANewPolicyVersion() {
        var policy = approve(versionPolicy(V2, V3), true);
        versionHashes.hashes.put(V3, "created later");
        assertThat(service.evaluate(versionChange("UPDATE", V1, V3), true).reasons()).singleElement().asString()
                .contains("without the content of version " + V3);
        assertThat(service.evaluate(versionChange("UPDATE", V1, V2), true).decision())
                .isEqualTo(AutonomyDecision.AUTO_APPROVE);

        actAs("author", false);
        var draft = service.updateDraft(policy.policyId(), versionPolicy(V2, V3));
        actAs("approver", true);
        service.approve(draft.policyId(), draft.version(), draft.contentHash());
        assertThat(service.evaluate(versionChange("UPDATE", V1, V3), true).decision())
                .isEqualTo(AutonomyDecision.AUTO_APPROVE);
    }

    @Test
    void policyIsNotApprovedIfAListedVersionChangedSinceTheDraft() {
        actAs("author", false);
        var draft = service.create(versionPolicy(V2));
        versionHashes.hashes.put(V2, "changed");
        actAs("approver", true);
        assertThatThrownBy(() -> service.approve(draft.policyId(), 1, draft.contentHash()))
                .isInstanceOf(AutonomyPolicyConflictException.class).hasMessageContaining(V2.toString());

        actAs("author", false);
        service.updateDraft(draft.policyId(), versionPolicy(V2));
        actAs("approver", true);
        assertThat(service.approve(draft.policyId(), 1, draft.contentHash()).status())
                .isEqualTo(AutonomyPolicyStatus.APPROVED);
    }

    /** Policies approved before the content was recorded. */
    @Test
    void policyWithoutRecordedContentNeedsAHuman() {
        var policy = approve(versionPolicy(V2), true);
        var stored = policyVersions.findByPolicyIdAndVersion(policy.policyId(), policy.version()).orElseThrow();
        stored.setVersionContentHashesJson(null);
        policyVersions.save(stored);
        assertThat(service.evaluate(versionChange("UPDATE", V1, V2), true).reasons()).singleElement().asString()
                .contains("without the content of version");
    }

    @Test
    void rolloutToAChangedVersionNeedsAHuman() {
        var i1 = UUID.randomUUID();
        var i2 = UUID.randomUUID();
        instanceTargets.add(i1, RESOURCE, OFFERING);
        instanceTargets.add(i2, OTHER_RESOURCE, OFFERING);
        approve(rolloutPolicy(2), true);
        rolloutDoes(ChangeRequestAction.UPDATE, V2, new UUID[]{i1, RESOURCE}, new UUID[]{i2, OTHER_RESOURCE});
        versionHashes.hashes.put(V2, "changed");

        assertThat(reasons(evaluateRollout(i1, i2))).singleElement().asString()
                .contains("has changed since the policy was approved");
    }

    // ---------------------------------------------------------------- firmware

    private static AutonomyPolicySpec firmwarePolicy(List<String> actions, Integer maxTargets, UUID... devices) {
        return new AutonomyPolicySpec("Firmware", null, new AutonomyPolicySpec.Scope(List.of(devices), List.of()),
                new AutonomyPolicySpec.Envelope(1, actions, List.of(
                        new AutonomyPolicySpec.AllowedChange("firmware", null, null, null, null,
                                AutonomyPolicySpec.VersionJump.PATCH),
                        new AutonomyPolicySpec.AllowedChange("version", null, null, null, List.of("1.2.4"))),
                        null, null, null, maxTargets), null);
    }

    private static AutonomyPolicySpec firmwarePolicy(UUID... devices) {
        return firmwarePolicy(List.of("FIRMWARE_UPDATE"), 2, devices);
    }

    private static ChangeRequest firmwareChangeRequest(RequesterType requester, List<UUID> devices, Change... declared) {
        var now = Instant.now();
        var changes = new java.util.ArrayList<>(devices.stream().map(d -> new Change(
                "resource." + d + ".FIRMWARE_UPDATE", "1.2.3", "Firmware 1.2.4", RecordedBy.SLM)).toList());
        changes.addAll(List.of(declared));
        return new ChangeRequest(UUID.randomUUID(), "firmware", null, null, ChangeRequestAction.FIRMWARE_UPDATE, null,
                devices.size() == 1 ? devices.get(0) : null, null, "firmware-rollout:7", devices, List.of(), null, null,
                null, null, List.of(), 1, 1, new Requester("alice", "resource_management", requester), null, null, null,
                null, null, changes, List.of(), List.of(), List.of(), List.of(), null, null, null, null,
                ReviewStatus.NOT_REQUIRED, null, false, now, now, now, null, List.of());
    }

    private void firmwareGoesTo(String from, String to, UUID... devices) {
        rolloutHandler.perTargetChanges = new org.eclipse.slm.service_management.features.change_requests.api.spi
                .ChangeRequestActionHandler.PerTargetChanges(ChangeRequestAction.FIRMWARE_UPDATE,
                java.util.Arrays.stream(devices).map(d -> org.eclipse.slm.service_management.features.change_requests
                        .api.spi.ChangeRequestActionHandler.TargetChange.ofFirmware(d, from, to)).toList());
    }

    private ApprovalEvaluation evaluateFirmware(UUID... devices) {
        return approvalEvaluator.evaluate(firmwareChangeRequest(RequesterType.SYSTEM, List.of(devices)), ONE_APPROVAL);
    }

    @Test
    void firmwareWithinTheEnvelopeIsApprovedForOneDeviceAndForARollout() {
        var policy = approve(firmwarePolicy(RESOURCE, OTHER_RESOURCE), true);

        firmwareGoesTo("1.2.3", "1.2.4", RESOURCE);
        assertThat(evaluateFirmware(RESOURCE)).isInstanceOf(ApprovalEvaluation.AutoApprove.class);

        firmwareGoesTo("1.2.3", "1.2.4", RESOURCE, OTHER_RESOURCE);
        assertThat(evaluateFirmware(RESOURCE, OTHER_RESOURCE)).isInstanceOfSatisfying(
                ApprovalEvaluation.AutoApprove.class,
                approve -> assertThat(approve.approverRef()).isEqualTo(policy.approverRef()));
    }

    /** The point of an action of its own: rules for services say nothing about firmware. */
    @Test
    void policiesForUpdatesAndRolloutsNeverApproveFirmware() {
        approve(firmwarePolicy(List.of("UPDATE", "ROLLOUT", "DEPLOY", "UNDEPLOY"), 5, RESOURCE, OTHER_RESOURCE), true);

        firmwareGoesTo("1.2.3", "1.2.4", RESOURCE);
        assertThat(reasons(evaluateFirmware(RESOURCE))).singleElement().asString()
                .contains("FIRMWARE_UPDATE is not allowed");
        firmwareGoesTo("1.2.3", "1.2.4", RESOURCE, OTHER_RESOURCE);
        assertThat(reasons(evaluateFirmware(RESOURCE, OTHER_RESOURCE))).singleElement().asString()
                .contains("FIRMWARE_UPDATE is not allowed");
    }

    @Test
    void firmwareOutsideTheVersionLimitNeedsAPerson() {
        approve(firmwarePolicy(RESOURCE, OTHER_RESOURCE), true);
        for (var versions : List.of(List.of("1.2.3", "2.0.0"), List.of("1.2.3", "1.3.0"), List.of("1.2.3", "1.2.2"),
                List.of("1.2.3.4", "1.2.4"), List.of("1.2.3", "1.2.4-rc.1"))) {
            firmwareGoesTo(versions.get(0), versions.get(1), RESOURCE, OTHER_RESOURCE);
            assertThat(reasons(evaluateFirmware(RESOURCE, OTHER_RESOURCE))).as("%s", versions).hasSize(2);
        }
    }

    @Test
    void firmwareRolloutWithTooManyOrUncoveredDevicesNeedsAPerson() {
        var third = UUID.randomUUID();
        approve(firmwarePolicy(List.of("FIRMWARE_UPDATE"), 1, RESOURCE, OTHER_RESOURCE), true);

        firmwareGoesTo("1.2.3", "1.2.4", RESOURCE, OTHER_RESOURCE);
        assertThat(reasons(evaluateFirmware(RESOURCE, OTHER_RESOURCE))).singleElement().asString()
                .contains("more than maxTargets 1");
        firmwareGoesTo("1.2.3", "1.2.4", RESOURCE, third);
        assertThat(reasons(evaluateFirmware(RESOURCE, third))).singleElement().asString()
                .contains("not covered").contains(third.toString()).doesNotContain(RESOURCE.toString());

        // devices no policy lists: the risk class decides
        firmwareGoesTo("1.2.3", "1.2.4", third);
        assertThat(evaluateFirmware(third)).isInstanceOf(ApprovalEvaluation.Abstain.class);
    }

    @Test
    void firmwareRolloutOverTheDevicesOfTwoPoliciesNeedsAPerson() {
        approve(firmwarePolicy(RESOURCE), true);
        approve(firmwarePolicy(OTHER_RESOURCE), true);
        firmwareGoesTo("1.2.3", "1.2.4", RESOURCE, OTHER_RESOURCE);

        assertThat(reasons(evaluateFirmware(RESOURCE, OTHER_RESOURCE))).singleElement().asString()
                .contains("2 autonomy policies");
    }

    @Test
    void firmwareNeedsAPersonIfAutonomyIsOffOrItsEffectIsUnknown() {
        var policy = approve(firmwarePolicy(RESOURCE, OTHER_RESOURCE), true);
        assertThat(reasons(evaluateFirmware(RESOURCE))).singleElement().asString().contains("is unknown");
        // the plan names another device than the change request
        firmwareGoesTo("1.2.3", "1.2.4", OTHER_RESOURCE);
        assertThat(reasons(evaluateFirmware(RESOURCE))).singleElement().asString().contains("is unknown");

        firmwareGoesTo("1.2.3", "1.2.4", RESOURCE);
        service.setLevel(policy.policyId(), AutonomyLevel.PROPOSE_ONLY, null);
        assertThat(reasons(evaluateFirmware(RESOURCE))).singleElement().asString().contains("PROPOSE_ONLY");
        service.setLevel(policy.policyId(), AutonomyLevel.ENVELOPE, null);
        service.setGlobalLevel(AutonomyLevel.PROPOSE_ONLY, null);
        assertThat(reasons(evaluateFirmware(RESOURCE))).singleElement().asString().contains("globally");
    }

    @Test
    void changesARequesterAddsToAFirmwareUpdateNeedAPerson() {
        approve(firmwarePolicy(RESOURCE), true);
        firmwareGoesTo("1.2.3", "1.2.4", RESOURCE);

        assertThat(reasons(approvalEvaluator.evaluate(firmwareChangeRequest(RequesterType.SYSTEM, List.of(RESOURCE),
                new Change("resource.x", null, "y", RecordedBy.REQUESTER)), ONE_APPROVAL))).singleElement().asString()
                .contains("only declared by the requester");
    }

    /** As for every change of a person: approved within the envelope, otherwise the normal way. */
    @Test
    void firmwareOfAPersonOutsideTheEnvelopeTakesTheNormalWay() {
        approve(firmwarePolicy(RESOURCE), true);
        var changeRequest = firmwareChangeRequest(RequesterType.HUMAN, List.of(RESOURCE));

        firmwareGoesTo("1.2.3", "1.2.4", RESOURCE);
        assertThat(approvalEvaluator.evaluate(changeRequest, ONE_APPROVAL))
                .isInstanceOf(ApprovalEvaluation.AutoApprove.class);
        firmwareGoesTo("1.2.3", "2.0.0", RESOURCE);
        assertThat(approvalEvaluator.evaluate(changeRequest, ONE_APPROVAL))
                .isInstanceOf(ApprovalEvaluation.Abstain.class);
    }

    @Test
    void firmwarePolicyHasToListDevicesAndLimitTheVersionJump() {
        var spec = firmwarePolicy(RESOURCE);
        var envelope = spec.envelope();
        assertThatThrownBy(() -> service.create(new AutonomyPolicySpec("p", null,
                new AutonomyPolicySpec.Scope(null, null, List.of(OFFERING)), envelope, null)))
                .isInstanceOf(AutonomyPolicyInvalidException.class).hasMessageContaining("resourceIds");
        for (var change : List.of(new AutonomyPolicySpec.AllowedChange("version", null, null, null, List.of("1.2.4")),
                new AutonomyPolicySpec.AllowedChange("firmware", null, null, null, List.of("1.2.4")),
                new AutonomyPolicySpec.AllowedChange("other", null, null, null, null,
                        AutonomyPolicySpec.VersionJump.PATCH))) {
            assertThatThrownBy(() -> service.create(new AutonomyPolicySpec("p", null, spec.scope(),
                    new AutonomyPolicySpec.Envelope(1, envelope.allowedActions(), List.of(change), null, null, null),
                    null))).isInstanceOf(AutonomyPolicyInvalidException.class).hasMessageContaining("maxVersionJump");
        }
    }
}
