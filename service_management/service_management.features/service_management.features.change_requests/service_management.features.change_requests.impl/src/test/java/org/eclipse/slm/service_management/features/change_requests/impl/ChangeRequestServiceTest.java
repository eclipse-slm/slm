package org.eclipse.slm.service_management.features.change_requests.impl;

import org.eclipse.slm.service_management.features.change_requests.api.RecordedBy;
import org.eclipse.slm.service_management.features.change_requests.api.ApproverType;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeControlSettings;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestAction;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestCreateRequest;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestState;
import org.eclipse.slm.service_management.features.change_requests.api.DecisionRequest;
import org.eclipse.slm.service_management.features.change_requests.api.Evidence;
import org.eclipse.slm.service_management.features.change_requests.api.EvidenceStatus;
import org.eclipse.slm.service_management.features.change_requests.api.RequesterType;
import org.eclipse.slm.service_management.features.change_requests.api.ReviewStatus;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequest;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestEventType;
import org.eclipse.slm.service_management.features.change_requests.api.RiskClass;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ApprovalEvaluation;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ApprovalPolicyEvaluator;
import org.eclipse.slm.service_management.features.service_deployment.api.events.ServiceOperationFinishedEvent;
import org.eclipse.slm.service_management.features.service_deployment.api.events.ServiceOperationType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import org.eclipse.slm.service_management.features.change_requests.api.spi.ChangeRequestActionHandler;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ExecutionResult;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ResolvedTarget;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ServiceInstanceVersionHistory;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ChangeRequestServiceTest {

    private static final UUID RESOURCE = UUID.randomUUID();

    private final Map<UUID, ChangeRequestEntity> store = new HashMap<>();

    private ChangeRequestJpaRepository repository;
    private RiskClassService riskClassService;
    private ChangeControlService changeControlService;
    private ChangeRequestActionHandler executor;
    private final java.util.concurrent.atomic.AtomicReference<String> contentHash =
            new java.util.concurrent.atomic.AtomicReference<>("hash-1");
    private final java.util.List<UUID> versionsRunBefore = new ArrayList<>();
    /** Version history of single instances; instances not in here have {@link #versionsRunBefore}. */
    private final Map<UUID, List<UUID>> versionsRunBeforeOf = new HashMap<>();
    private boolean noPreviousVersion;
    private final Map<UUID, String> currentContent = new HashMap<>();
    private final MutableClock clock = new MutableClock();

    static final class MutableClock extends java.time.Clock {
        Instant now = Instant.parse("2026-12-16T10:00:00Z");
        @Override public java.time.ZoneId getZone() { return java.time.ZoneOffset.UTC; }
        @Override public java.time.Clock withZone(java.time.ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }
    private ResourceAccess resourceAccess;
    private final List<ApprovalPolicyEvaluator> evaluators = new ArrayList<>();
    private ChangeRequestService service;
    private boolean executeOnApproval = true;
    private int defaultRiskClass = 1;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        repository = mock(ChangeRequestJpaRepository.class);
        when(repository.save(any())).thenAnswer(inv -> {
            ChangeRequestEntity e = inv.getArgument(0);
            store.put(e.id, e);
            return e;
        });
        when(repository.findById(any())).thenAnswer(inv -> Optional.ofNullable(store.get(inv.<UUID>getArgument(0))));
        when(repository.findByJobId(any())).thenAnswer(inv -> store.values().stream()
                .filter(e -> e.jobIds.contains(inv.<String>getArgument(0))).findFirst());

        riskClassService = mock(RiskClassService.class);
        when(riskClassService.get(any(Integer.class))).thenAnswer(inv -> RiskClassService.DEFAULTS.get(inv.getArgument(0)));
        when(riskClassService.find(any(Integer.class)))
                .thenAnswer(inv -> Optional.of(RiskClassService.DEFAULTS.get(inv.<Integer>getArgument(0))));
        when(riskClassService.getAll()).thenReturn(RiskClassService.DEFAULTS);

        changeControlService = mock(ChangeControlService.class);
        when(changeControlService.getSettings()).thenAnswer(inv -> new ChangeControlSettings(true, executeOnApproval, defaultRiskClass, 72, 1));

        executor = mock(ChangeRequestActionHandler.class);
        when(executor.supports(any())).thenReturn(true);
        when(executor.execute(any(), any())).thenReturn(new ExecutionResult(UUID.randomUUID(), "job-1"));
        when(executor.contentHash(any())).thenAnswer(inv -> contentHash.get());
        when(executor.resolve(any(), any())).thenAnswer(inv -> {
            ChangeRequestCreateRequest r = inv.getArgument(0);
            var instance = r.targetServiceInstanceId();
            return new ResolvedTarget(RESOURCE, instance, r.targetRef(), List.of(RESOURCE),
                    instance == null ? List.of() : List.of(instance), null, null, null, r.toVersionId());
        });
        when(repository.findApprovalFreeAgentRollbacksSince(any())).thenAnswer(inv -> store.values().stream()
                .filter(e -> e.requesterType == RequesterType.AGENT && !e.createdAt.isBefore(inv.<Instant>getArgument(0))
                        && (e.action == ChangeRequestAction.ROLLBACK || e.action == ChangeRequestAction.ROLLOUT)).toList());
        when(repository.findByTarget(any(), any(), any())).thenAnswer(inv -> store.values().stream()
                .filter(e -> inv.getArgument(0).equals(e.targetServiceInstanceId))
                .filter(e -> inv.getArgument(2) == null || !e.createdAt.isBefore(inv.<Instant>getArgument(2))).toList());

        resourceAccess = mock(ResourceAccess.class);
        when(resourceAccess.mayRead(any(), any())).thenReturn(true);

        ObjectProvider<ApprovalPolicyEvaluator> provider = mock(ObjectProvider.class);
        when(provider.orderedStream()).thenAnswer(inv -> Stream.concat(evaluators.stream(),
                Stream.of(new RiskClassApprovalEvaluator())));

        ObjectProvider<ChangeRequestActionHandler> handlers = mock(ObjectProvider.class);
        when(handlers.orderedStream()).thenAnswer(inv -> Stream.of(executor));
        service = new ChangeRequestService(repository, riskClassService, changeControlService,
                new RiskClassApproverResolver(riskClassService), provider, handlers, resourceAccess,
                mock(ApplicationEventPublisher.class), clock);
        ObjectProvider<ServiceInstanceVersionHistory> history = mock(ObjectProvider.class);
        when(history.getIfAvailable()).thenReturn(id -> {
            var versions = versionsRunBeforeOf.getOrDefault(id, versionsRunBefore);
            return versions.stream().map(v -> new ServiceInstanceVersionHistory.RanVersion(v, "content-" + v,
                    v.equals(versions.get(0)) && !noPreviousVersion)).toList();
        });
        service.setVersionHistory(history);
        ObjectProvider<org.eclipse.slm.service_management.features.change_requests.api.spi.VersionContentHash> hashes =
                mock(ObjectProvider.class);
        when(hashes.getIfAvailable()).thenReturn((offering, version) ->
                Optional.of(currentContent.getOrDefault(version, "content-" + version)));
        service.setVersionContentHash(hashes);
        var defaultSystem = new JwtAuthenticationToken(Jwt.withTokenValue("system").header("alg", "none").subject("sm")
                .claim("preferred_username", "service-account-service-management").build());
        service.setSystemAuthentication(() -> defaultSystem);
    }

    private static Caller caller(String subject, String... roles) {
        var jwt = Jwt.withTokenValue("token-" + subject).header("alg", "none").subject(subject)
                .claim("preferred_username", subject).claim("groups", List.of()).build();
        var authorities = Stream.of(roles).map(r -> new SimpleGrantedAuthority("ROLE_" + r)).toList();
        return Caller.of(new JwtAuthenticationToken(jwt, authorities));
    }

    private static final Caller AGENT = caller("agent", "slm-user", "slm-agent");
    private static final Caller ALICE = caller("alice", "slm-user", "slm-operator", "slm-approver");
    private static final Caller BOB = caller("bob", "slm-user", "slm-operator", "slm-approver");
    private static final Caller CAROL = caller("carol", "slm-user", "slm-operator", "slm-approver");
    private static final Caller DAVE = caller("dave", "slm-user", "slm-operator");
    private static final Caller ADMIN = caller("admin", "slm-user", "slm-operator", "slm-admin");
    private static final Caller ADMIN2 = caller("admin2", "slm-user", "slm-operator", "slm-admin");
    private static final Caller SERVICE_ACCOUNT = caller("service-account-some-client", "slm-user", "slm-operator",
            "slm-approver");

    private static ChangeRequestCreateRequest update(int riskClass, List<Evidence> evidence) {
        return new ChangeRequestCreateRequest("Change setting", "Reason for the change",
                ChangeRequestAction.UPDATE, null, UUID.randomUUID(), null, null, null, UUID.randomUUID(), null, riskClass,
                null, null, null, null, "diff", List.of(), evidence, null);
    }

    @Test
    void riskClass1NeedsOnePersonAndExecutesOnApproval() {
        var cr = service.create(update(1, List.of()), AGENT);
        assertThat(cr.state()).isEqualTo(ChangeRequestState.SUBMITTED);
        assertThat(cr.requiredApprovals()).isEqualTo(1);
        assertThat(cr.requester().type()).isEqualTo(RequesterType.AGENT);

        var approved = service.approve(cr.id(), new DecisionRequest("ok", null), ALICE);

        assertThat(approved.state()).isEqualTo(ChangeRequestState.EXECUTING);
        assertThat(approved.jobIds()).containsExactly("job-1");
        verify(executor).execute(any(), any());
    }

    @Test
    void riskClass2NeedsTwoDifferentPersons() {
        var cr = service.create(update(2, List.of()), AGENT);

        var once = service.approve(cr.id(), null, ALICE);
        assertThat(once.state()).isEqualTo(ChangeRequestState.SUBMITTED);
        assertThatThrownBy(() -> service.approve(cr.id(), null, ALICE)).isInstanceOf(ResponseStatusException.class);

        var twice = service.approve(cr.id(), null, BOB);
        assertThat(twice.state()).isEqualTo(ChangeRequestState.EXECUTING);
    }

    @Test
    void agentsNeverApproveAndNobodyApprovesOwnRequest() {
        var byAlice = service.create(update(1, List.of()), ALICE);
        assertThatThrownBy(() -> service.approve(byAlice.id(), null, ALICE)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.approve(byAlice.id(), null, AGENT)).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void agentsCannotProposeSafetyClass() {
        assertThatThrownBy(() -> service.create(update(3, List.of()), AGENT)).isInstanceOf(AccessDeniedException.class);
        assertThat(service.create(update(3, List.of()), ALICE).state()).isEqualTo(ChangeRequestState.SUBMITTED);
    }

    @Test
    void raisingToAClassClosedToAgentsRejectsAgentRequest() {
        var cr = service.create(update(1, List.of()), AGENT);
        assertThatThrownBy(() -> service.approve(cr.id(), new DecisionRequest("safety", 3), ALICE))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(store.get(cr.id()).state).isEqualTo(ChangeRequestState.REJECTED);
    }

    @Test
    void riskClassCannotBeLowered() {
        var cr = service.create(update(2, List.of()), AGENT);
        assertThatThrownBy(() -> service.approve(cr.id(), new DecisionRequest(null, 1), ALICE))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void requestedRiskClassCannotGoBelowTheDefault() {
        var cr = service.create(update(0, List.of(new Evidence("STAGING_TEST", EvidenceStatus.PASSED, "r", "ok"))), AGENT);
        assertThat(cr.riskClass()).isEqualTo(1);
        assertThat(cr.state()).isEqualTo(ChangeRequestState.SUBMITTED);
        assertThat(service.create(update(0, List.of()), ADMIN).riskClass()).isZero();
    }

    @Test
    void riskClassNeverApprovesChangesOfAgentsAutomatically() {
        defaultRiskClass = 0;
        var cr = service.create(update(0, List.of(new Evidence("STAGING_TEST", EvidenceStatus.PASSED, "r", "ok"))), AGENT);
        assertThat(cr.state()).isEqualTo(ChangeRequestState.SUBMITTED);
        assertThat(cr.escalationReasons()).singleElement().asString().contains("approval policy");
        var bySa = service.create(update(0, List.of(new Evidence("STAGING_TEST", EvidenceStatus.PASSED, "r", "ok"))),
                SERVICE_ACCOUNT);
        assertThat(bySa.requester().type()).isEqualTo(RequesterType.AGENT);
        assertThat(bySa.state()).isEqualTo(ChangeRequestState.SUBMITTED);
        var byDevice = service.create(update(0, List.of(new Evidence("STAGING_TEST", EvidenceStatus.PASSED, "r", "ok"))),
                caller("guard", "slm-user", "slm-operator", "slm-device"));
        assertThat(byDevice.requester().type()).isEqualTo(RequesterType.AGENT);
    }

    @Test
    void riskClass0NeedsEvidence() {
        defaultRiskClass = 0;
        var cr = service.create(update(0, List.of()), ALICE);
        assertThat(cr.state()).isEqualTo(ChangeRequestState.SUBMITTED);
        assertThat(cr.escalationReasons()).containsExactly("No evidence attached");
    }

    @Test
    void riskClass0IsApprovedAutomaticallyWithPassedEvidence() {
        defaultRiskClass = 0;
        var cr = service.create(update(0, List.of(new Evidence("STAGING_TEST", EvidenceStatus.PASSED, "r", "ok"))), ALICE);
        assertThat(cr.state()).isEqualTo(ChangeRequestState.EXECUTING);
        assertThat(cr.evidence()).singleElement().satisfies(e ->
                assertThat(e.recordedBy()).isEqualTo(org.eclipse.slm.service_management.features.change_requests.api.RecordedBy.REQUESTER));
        assertThat(cr.approvals()).singleElement().satisfies(a -> {
            assertThat(a.approverType()).isEqualTo(ApproverType.POLICY);
            assertThat(a.approverRef()).isEqualTo("risk-class:0");
        });
    }

    @Test
    void riskClass0EscalatesWhenEvidenceFailed() {
        defaultRiskClass = 0;
        var cr = service.create(update(0, List.of(new Evidence("STAGING_TEST", EvidenceStatus.FAILED, "r", "red"))), ALICE);
        assertThat(cr.state()).isEqualTo(ChangeRequestState.SUBMITTED);
        assertThat(cr.requiredApprovals()).isEqualTo(1);
        assertThat(cr.escalationReasons()).containsExactly("Evidence STAGING_TEST is FAILED");
    }

    @Test
    void policyEvaluatorApprovesWithReviewDeadline() {
        var due = Instant.parse("2027-01-01T00:00:00Z");
        evaluators.add((cr, rc) -> new ApprovalEvaluation.AutoApprove("policy:p1@3", due));
        var cr = service.create(update(1, List.of()), AGENT);
        assertThat(cr.state()).isEqualTo(ChangeRequestState.EXECUTING);
        assertThat(cr.reviewStatus()).isEqualTo(ReviewStatus.PENDING);
        assertThat(cr.reviewDueAt()).isEqualTo(due);
        assertThat(service.countByTargetAndApproverTypeSince(RESOURCE, ApproverType.POLICY, null)).isZero();

        assertThatThrownBy(() -> service.confirmReview(cr.id(), null, AGENT)).isInstanceOf(AccessDeniedException.class);
        assertThat(service.confirmReview(cr.id(), "fine", BOB).reviewStatus()).isEqualTo(ReviewStatus.CONFIRMED);
    }

    @Test
    void diffIsBuiltByTheSlmAndTheRequestersTextIsIgnored() {
        executeOnApproval = false;
        when(executor.diff(any())).thenReturn("--- version a\n+++ version b\n");
        var cr = service.create(update(1, List.of()), AGENT);
        assertThat(cr.diffText()).isEqualTo("--- version a\n+++ version b\n");

        when(executor.diff(any())).thenReturn(null);
        assertThat(service.create(update(1, List.of()), AGENT).diffText()).isNull();

        when(executor.diff(any())).thenThrow(new IllegalStateException("offering service down"));
        assertThat(service.create(update(1, List.of()), AGENT).diffText()).isNull();
    }

    @Test
    void policyEvaluatorEscalatesWithReasons() {
        evaluators.add((cr, rc) -> new ApprovalEvaluation.RequireHuman(List.of("HoldTime 4 s outside 0.5-3 s")));
        var cr = service.create(update(1, List.of()), AGENT);
        assertThat(cr.state()).isEqualTo(ChangeRequestState.SUBMITTED);
        assertThat(cr.escalationReasons()).containsExactly("HoldTime 4 s outside 0.5-3 s");
    }

    @Test
    void withoutExecuteOnApprovalAnOperatorExecutes() {
        executeOnApproval = false;
        var cr = service.create(update(1, List.of()), AGENT);
        assertThat(service.approve(cr.id(), null, ALICE).state()).isEqualTo(ChangeRequestState.APPROVED);
        verify(executor, never()).execute(any(), any());

        assertThatThrownBy(() -> service.execute(cr.id(), AGENT)).isInstanceOf(AccessDeniedException.class);
        assertThat(service.execute(cr.id(), CAROL).state()).isEqualTo(ChangeRequestState.EXECUTING);
    }

    @Test
    void rejectEndsTheRequest() {
        var cr = service.create(update(1, List.of()), AGENT);
        assertThat(service.reject(cr.id(), new DecisionRequest("no", null), ALICE).state())
                .isEqualTo(ChangeRequestState.REJECTED);
        assertThatThrownBy(() -> service.approve(cr.id(), null, BOB)).isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void rollbackToAVersionThatNeverRanNeedsApproval() {
        var request = rollback(UUID.randomUUID(), UUID.randomUUID());
        assertThat(service.create(request, AGENT).state()).isEqualTo(ChangeRequestState.SUBMITTED);
        assertThat(service.create(request, ALICE).state()).isEqualTo(ChangeRequestState.SUBMITTED);
    }

    private static ChangeRequestCreateRequest rollback(UUID instance, UUID version) {
        return new ChangeRequestCreateRequest("Back", null, ChangeRequestAction.ROLLBACK, null, instance, null, null,
                null, version, null, 2, null, null, null, null, null, null, null, null);
    }

    @Test
    void personsRollBackToAnyVersionThatRanBeforeWithoutApproval() {
        var previous = UUID.randomUUID();
        var older = UUID.randomUUID();
        versionsRunBefore.addAll(List.of(previous, older));
        var cr = service.create(rollback(UUID.randomUUID(), older), ALICE);
        assertThat(cr.state()).isEqualTo(ChangeRequestState.EXECUTING);
        assertThat(cr.approvals()).singleElement().satisfies(a -> assertThat(a.approverType()).isEqualTo(ApproverType.POLICY));
    }

    @Test
    void rollbackToAVersionWhoseContentChangedNeedsApproval() {
        var previous = UUID.randomUUID();
        versionsRunBefore.add(previous);
        currentContent.put(previous, "overwritten");
        assertThat(service.create(rollback(UUID.randomUUID(), previous), ALICE).state())
                .isEqualTo(ChangeRequestState.SUBMITTED);
    }

    @Test
    void agentsRollBackOnlyToThePreviousVersionAndOnlyOncePerDay() {
        var previous = UUID.randomUUID();
        var older = UUID.randomUUID();
        versionsRunBefore.addAll(List.of(previous, older));
        var instance = UUID.randomUUID();
        assertThat(service.create(rollback(instance, older), AGENT).state()).isEqualTo(ChangeRequestState.SUBMITTED);
        assertThat(service.create(rollback(instance, previous), AGENT).state()).isEqualTo(ChangeRequestState.EXECUTING);
        assertThat(service.create(rollback(instance, previous), AGENT).state()).isEqualTo(ChangeRequestState.SUBMITTED);
        clock.now = clock.now.plus(java.time.Duration.ofHours(25));
        assertThat(service.create(rollback(instance, previous), AGENT).state()).isEqualTo(ChangeRequestState.EXECUTING);
    }

    @Test
    void withoutAPreviousVersionAgentRollbacksNeedApproval() {
        // e.g. right after a rollback to the first version: the newer version ran, but it is not the previous one
        var newer = UUID.randomUUID();
        versionsRunBefore.add(newer);
        noPreviousVersion = true;
        assertThat(service.create(rollback(UUID.randomUUID(), newer), AGENT).state())
                .isEqualTo(ChangeRequestState.SUBMITTED);
        assertThat(service.create(rollback(UUID.randomUUID(), newer), ALICE).state())
                .isEqualTo(ChangeRequestState.EXECUTING);
    }

    @Test
    void expiredApprovalIsNotExecuted() {
        executeOnApproval = false;
        var cr = service.create(update(1, List.of()), AGENT);
        service.approve(cr.id(), null, ALICE);
        clock.now = clock.now.plus(java.time.Duration.ofHours(73));
        var result = service.execute(cr.id(), CAROL);
        assertThat(result.state()).isEqualTo(ChangeRequestState.FAILED);
        assertThat(result.executionDetail()).contains("expired");
        verify(executor, never()).execute(any(), any());
    }

    @SuppressWarnings("unchecked")
    private java.util.concurrent.atomic.AtomicReference<String> revokeApprovals() {
        var reason = new java.util.concurrent.atomic.AtomicReference<String>();
        ObjectProvider<org.eclipse.slm.service_management.features.change_requests.api.spi.ApprovalValidity> validity =
                mock(ObjectProvider.class);
        when(validity.orderedStream()).thenAnswer(inv -> Stream.of(
                (org.eclipse.slm.service_management.features.change_requests.api.spi.ApprovalValidity)
                        changeRequest -> Optional.ofNullable(reason.get())));
        service.setApprovalValidity(validity);
        return reason;
    }

    @Test
    void approvalThatNoLongerHoldsIsNotExecuted() {
        var revoked = revokeApprovals();
        executeOnApproval = false;
        var cr = service.create(update(1, List.of()), AGENT);
        service.approve(cr.id(), null, ALICE);
        revoked.set("Autonomy was switched off");
        var result = service.execute(cr.id(), CAROL);
        assertThat(result.state()).isEqualTo(ChangeRequestState.FAILED);
        assertThat(result.executionDetail()).isEqualTo("Autonomy was switched off");
        verify(executor, never()).execute(any(), any());
    }

    @Test
    void heldBackOperationDoesNotStartOnceTheApprovalNoLongerHolds() {
        var revoked = revokeApprovals();
        var cr = service.create(update(1, List.of()), AGENT);
        service.approve(cr.id(), null, ALICE);
        assertThat(service.executionOf(cr.id())).isPresent();
        revoked.set("Autonomy was switched off");
        assertThat(service.executionOf(cr.id())).isEmpty();
        var failed = service.get(cr.id(), ALICE);
        assertThat(failed.state()).isEqualTo(ChangeRequestState.FAILED);
        assertThat(failed.executionDetail()).isEqualTo("Autonomy was switched off");
        assertThat(failed.finishedAt()).isNotNull();
    }

    @Test
    void heldBackOperationDoesNotStartOnceTheApprovalExpired() {
        var cr = service.create(update(1, List.of()), AGENT);
        service.approve(cr.id(), null, ALICE);
        assertThat(service.executionOf(cr.id())).isPresent();
        clock.now = clock.now.plus(java.time.Duration.ofHours(73));
        assertThat(service.executionOf(cr.id())).isEmpty();
        var failed = service.get(cr.id(), ALICE);
        assertThat(failed.state()).isEqualTo(ChangeRequestState.FAILED);
        assertThat(failed.executionDetail()).contains("expired");
    }

    @Test
    void failingValidityCheckCountsAsRevoked() {
        executeOnApproval = false;
        @SuppressWarnings("unchecked")
        ObjectProvider<org.eclipse.slm.service_management.features.change_requests.api.spi.ApprovalValidity> validity =
                mock(ObjectProvider.class);
        when(validity.orderedStream()).thenAnswer(inv -> Stream.of(
                (org.eclipse.slm.service_management.features.change_requests.api.spi.ApprovalValidity) changeRequest -> {
                    throw new IllegalStateException("db down");
                }));
        service.setApprovalValidity(validity);
        var cr = service.create(update(1, List.of()), AGENT);
        service.approve(cr.id(), null, ALICE);
        var result = service.execute(cr.id(), CAROL);
        assertThat(result.state()).isEqualTo(ChangeRequestState.FAILED);
        assertThat(result.executionDetail()).isEqualTo("The approval could not be verified");
    }

    @Test
    void changedContentAfterApprovalIsNotExecuted() {
        executeOnApproval = false;
        var cr = service.create(update(1, List.of()), AGENT);
        assertThat(store.get(cr.id()).contentHash).isEqualTo("hash-1");
        service.approve(cr.id(), null, ALICE);
        contentHash.set("hash-2");
        var result = service.execute(cr.id(), CAROL);
        assertThat(result.state()).isEqualTo(ChangeRequestState.FAILED);
        assertThat(result.executionDetail()).contains("content hash");
    }

    @Test
    void executionRunsAsSystemOnBehalfOfTheLastApprover() {
        var system = new JwtAuthenticationToken(Jwt.withTokenValue("system").header("alg", "none").subject("sm")
                .claim("preferred_username", "service-account-service-management").build());
        service.setSystemAuthentication(() -> system);
        var cr = service.create(update(1, List.of()), AGENT);
        var result = service.approve(cr.id(), null, ALICE);
        assertThat(result.executedOnBehalfOf()).isEqualTo("alice");
        verify(executor).execute(any(), org.mockito.ArgumentMatchers.eq(system));
    }

    @Test
    void secretOptionValuesAreMaskedButExecutedWithTheRealValue() {
        when(executor.secretOptionIds(any(), any())).thenReturn(java.util.Set.of("db|PASSWORD"));
        var request = new ChangeRequestCreateRequest("Deploy", "Reason", ChangeRequestAction.UPDATE, null,
                UUID.randomUUID(), null, null, UUID.randomUUID(), UUID.randomUUID(),
                List.of(new org.eclipse.slm.service_management.features.change_requests.api.ServiceOptionValueInput("db|PASSWORD", "s3cret"),
                        new org.eclipse.slm.service_management.features.change_requests.api.ServiceOptionValueInput("PORT", 8080)),
                1, null, null, null, null, null, List.of(), List.of(), null);
        var cr = service.create(request, AGENT);
        assertThat(cr.serviceOptionValues()).extracting(v -> v.value()).containsExactly(ChangeRequestMapper.MASK, 8080);
        assertThat(cr.changes()).noneSatisfy(c -> assertThat(String.valueOf(c.newValue())).contains("s3cret"));
        assertThat(service.get(cr.id(), ALICE).serviceOptionValues().get(0).value()).isEqualTo(ChangeRequestMapper.MASK);

        var executed = org.mockito.ArgumentCaptor.forClass(
                org.eclipse.slm.service_management.features.change_requests.api.ChangeRequest.class);
        service.approve(cr.id(), null, ALICE);
        verify(executor).execute(executed.capture(), any());
        assertThat(executed.getValue().serviceOptionValues().get(0).value()).isEqualTo("s3cret");
    }

    @Test
    void optionChangesShowTheCurrentValueAsOldValueSecretOnesMasked() {
        when(executor.secretOptionIds(any(), any())).thenReturn(java.util.Set.of("db|PASSWORD"));
        when(executor.currentOptionValues(any())).thenReturn(java.util.Map.of("LIMIT", "5", "db|PASSWORD", "0ld"));
        var request = new ChangeRequestCreateRequest("Tune", "Reason", ChangeRequestAction.UPDATE, null,
                UUID.randomUUID(), null, null, null, UUID.randomUUID(),
                List.of(new org.eclipse.slm.service_management.features.change_requests.api.ServiceOptionValueInput("LIMIT", 7),
                        new org.eclipse.slm.service_management.features.change_requests.api.ServiceOptionValueInput("db|PASSWORD", "n3w"),
                        new org.eclipse.slm.service_management.features.change_requests.api.ServiceOptionValueInput("NEW", "x")),
                1, null, null, null, null, null, List.of(), List.of(), null);
        var changes = service.create(request, AGENT).changes();
        assertThat(changes).filteredOn(c -> c.key().startsWith("option.")).extracting(c -> c.oldValue() + "->" + c.newValue())
                .containsExactly("5->7", ChangeRequestMapper.MASK + "->" + ChangeRequestMapper.MASK, "null->x");
    }

    @Test
    void evidenceOfTheSlmIsAddedBeforeThePoliciesDecideAndMarkedAsSuch() {
        var seen = new java.util.ArrayList<List<Evidence>>();
        evaluators.add((cr, riskClass) -> {
            seen.add(cr.evidence());
            return ApprovalEvaluation.abstain();
        });
        when(executor.evidence(any())).thenReturn(List.of(new Evidence("POST_DEPLOYMENT_CHECK", EvidenceStatus.PASSED, "ref", "s")));
        var claimed = new Evidence("POST_DEPLOYMENT_CHECK", EvidenceStatus.PASSED, "x", "claimed", RecordedBy.SLM);

        var cr = service.create(update(1, List.of(claimed)), AGENT);

        assertThat(cr.evidence()).extracting(Evidence::recordedBy).containsExactly(RecordedBy.REQUESTER, RecordedBy.SLM);
        assertThat(seen).containsExactly(cr.evidence());
    }

    @Test
    void failingEvidenceLookupDoesNotStopTheSubmission() {
        when(executor.evidence(any())).thenThrow(new IllegalStateException("down"));
        var cr = service.create(update(1, List.of()), AGENT);
        assertThat(cr.state()).isEqualTo(ChangeRequestState.SUBMITTED);
        assertThat(cr.evidence()).isEmpty();
    }

    @Test
    void withoutSystemIdentityNothingIsExecuted() {
        service.setSystemAuthentication(null);
        var cr = service.create(update(1, List.of()), AGENT);
        var result = service.approve(cr.id(), null, ALICE);
        assertThat(result.state()).isEqualTo(ChangeRequestState.FAILED);
        assertThat(result.executionDetail()).contains("system identity");
        verify(executor, org.mockito.Mockito.never()).execute(any(), any());
    }

    @Test
    void contentThatCannotBeVerifiedIsNotExecuted() {
        contentHash.set(null);
        var cr = service.create(update(1, List.of()), AGENT);
        var result = service.approve(cr.id(), null, ALICE);
        assertThat(result.state()).isEqualTo(ChangeRequestState.FAILED);
        assertThat(result.executionDetail()).contains("cannot be verified");
    }

    @Test
    void deferredOperationsGetTheExecutionOnlyWhileTheChangeRequestExecutes() {
        var cr = service.create(update(1, List.of()), AGENT);
        assertThat(service.executionOf(cr.id())).isEmpty();
        service.approve(cr.id(), null, ALICE);
        var execution = service.executionOf(cr.id()).orElseThrow();
        assertThat(execution.changeRequestId()).isEqualTo(cr.id());
        assertThat(execution.resourceIds()).contains(RESOURCE);
        assertThat(execution.onBehalfOf()).isEqualTo("alice");
        service.complete(cr.id(), true, "done");
        assertThat(service.executionOf(cr.id())).isEmpty();
    }

    /** A change request of action ROLLOUT whose handler names the given rollback targets (all to {@code version}). */
    private ChangeRequestCreateRequest rolloutBackTo(UUID version, UUID... instances) {
        return rolloutBackTo(version, List.of(instances), List.of(instances));
    }

    /** As above, with the affected service instances of the change request given separately from the named targets. */
    private ChangeRequestCreateRequest rolloutBackTo(UUID version, List<UUID> named, List<UUID> affected) {
        var offering = UUID.randomUUID();
        when(executor.rollbackTargets(any())).thenReturn(named.stream()
                .map(i -> new ChangeRequestActionHandler.RollbackTarget(i, offering, version)).toList());
        org.mockito.Mockito.doReturn(new ResolvedTarget(null, null, "rollout-2", List.of(RESOURCE), affected,
                offering, null, null, version)).when(executor).resolve(any(), any());
        return new ChangeRequestCreateRequest("Back to version", null, ChangeRequestAction.ROLLOUT, null, null,
                "rollout-2", null, null, null, null, 1, null, null, null, null, null, null, null, null);
    }

    /** History of the two targets of {@link #rollbackRuleForEveryTarget} (newest first, first = directly previous). */
    enum TargetHistory {
        /** The version is the directly previous one of both targets. */
        PREVIOUS_ON_ALL,
        /** Both targets ran the version, on the first it is older than the directly previous one. */
        RAN_ON_ALL_NOT_PREVIOUS_ON_ONE,
        /** The second target never ran the version. */
        NEVER_RAN_ON_ONE,
        /** Both ran it, but its content changed since. */
        CONTENT_CHANGED
    }

    /**
     * Rule A3 for every target of a change request with rollback targets (e.g. a rollout back to a version or to the
     * previous versions): persons to any version every target ran with the same content, agents only to the directly
     * previous version of every target.
     */
    @org.junit.jupiter.params.ParameterizedTest(name = "{0} / {1} -> {2}")
    @org.junit.jupiter.params.provider.CsvSource({
            "PERSON, PREVIOUS_ON_ALL,               EXECUTING, :version-ran-before",
            "PERSON, RAN_ON_ALL_NOT_PREVIOUS_ON_ONE, EXECUTING, :version-ran-before",
            "PERSON, NEVER_RAN_ON_ONE,              SUBMITTED, ",
            "PERSON, CONTENT_CHANGED,               SUBMITTED, ",
            "AGENT,  PREVIOUS_ON_ALL,               EXECUTING, :previous-version",
            "AGENT,  RAN_ON_ALL_NOT_PREVIOUS_ON_ONE, SUBMITTED, ",
            "AGENT,  NEVER_RAN_ON_ONE,              SUBMITTED, ",
            "AGENT,  CONTENT_CHANGED,               SUBMITTED, ",
            "DEVICE, PREVIOUS_ON_ALL,               EXECUTING, :previous-version",
            "DEVICE, RAN_ON_ALL_NOT_PREVIOUS_ON_ONE, SUBMITTED, ",
    })
    void rollbackRuleForEveryTarget(String requester, TargetHistory history, ChangeRequestState expected,
                                    String approverRefSuffix) {
        var version = UUID.randomUUID();
        var other = UUID.randomUUID();
        var first = UUID.randomUUID();
        var second = UUID.randomUUID();
        switch (history) {
            case PREVIOUS_ON_ALL -> {
                versionsRunBeforeOf.put(first, List.of(version, other));
                versionsRunBeforeOf.put(second, List.of(version));
            }
            case RAN_ON_ALL_NOT_PREVIOUS_ON_ONE -> {
                versionsRunBeforeOf.put(first, List.of(other, version));
                versionsRunBeforeOf.put(second, List.of(version));
            }
            case NEVER_RAN_ON_ONE -> {
                versionsRunBeforeOf.put(first, List.of(version));
                versionsRunBeforeOf.put(second, List.of(other));
            }
            case CONTENT_CHANGED -> {
                versionsRunBeforeOf.put(first, List.of(version));
                versionsRunBeforeOf.put(second, List.of(version));
                currentContent.put(version, "overwritten");
            }
        }
        var caller = switch (requester) {
            case "PERSON" -> ALICE;
            case "AGENT" -> AGENT;
            default -> caller("device", "slm-user", "slm-device");
        };

        var cr = service.create(rolloutBackTo(version, first, second), caller);

        assertThat(cr.requester().type()).isEqualTo(requester.equals("PERSON") ? RequesterType.HUMAN : RequesterType.AGENT);
        assertThat(cr.state()).isEqualTo(expected);
        if (approverRefSuffix != null) {
            assertThat(cr.approvals()).singleElement().satisfies(a -> {
                assertThat(a.approverType()).isEqualTo(ApproverType.POLICY);
                assertThat(a.approverRef()).endsWith(approverRefSuffix);
            });
            assertThat(cr.executedOnBehalfOf()).isEqualTo(caller.subject());
        } else {
            assertThat(cr.approvals()).isEmpty();
        }
    }

    @Test
    void agentRollbacksOfSeveralTargetsCountTowardsTheDailyLimitOfEach() {
        var previous = UUID.randomUUID();
        var first = UUID.randomUUID();
        var second = UUID.randomUUID();
        versionsRunBeforeOf.put(first, List.of(previous));
        versionsRunBeforeOf.put(second, List.of(previous));
        assertThat(service.create(rolloutBackTo(previous, first, second), AGENT).state())
                .isEqualTo(ChangeRequestState.EXECUTING);
        // the limit (1 per instance and day) is used up for both instances, also for a single rollback
        assertThat(service.create(rolloutBackTo(previous, first, second), AGENT).state())
                .isEqualTo(ChangeRequestState.SUBMITTED);
        assertThat(service.create(rollback(second, previous), AGENT).state()).isEqualTo(ChangeRequestState.SUBMITTED);
        assertThat(service.create(rolloutBackTo(previous, first, second), ALICE).state())
                .isEqualTo(ChangeRequestState.EXECUTING);
    }

    @Test
    void rollbackTargetsThatLeaveOutAnAffectedInstanceExemptNothing() {
        var previous = UUID.randomUUID();
        var first = UUID.randomUUID();
        var leftOut = UUID.randomUUID();
        versionsRunBeforeOf.put(first, List.of(previous));
        versionsRunBeforeOf.put(leftOut, List.of(UUID.randomUUID()));   // would need an approval

        var cr = service.create(rolloutBackTo(previous, List.of(first), List.of(first, leftOut)), ALICE);

        assertThat(cr.state()).isEqualTo(ChangeRequestState.SUBMITTED);
        assertThat(service.create(rolloutBackTo(previous, List.of(first, leftOut, UUID.randomUUID()),
                List.of(first, leftOut)), ALICE).state()).isEqualTo(ChangeRequestState.SUBMITTED);
    }

    @Test
    void changeRequestsWithoutRollbackTargetsFollowTheRiskClass() {
        // e.g. a rollout that updates: the handler names no rollback targets
        org.mockito.Mockito.doReturn(new ResolvedTarget(null, null, "rollout-3", List.of(RESOURCE),
                List.of(UUID.randomUUID()), null, null, null, null)).when(executor).resolve(any(), any());
        var request = new ChangeRequestCreateRequest("Update", null, ChangeRequestAction.ROLLOUT, null, null,
                "rollout-3", null, null, null, null, 1, null, null, null, null, null, null, null, null);
        assertThat(service.create(request, ALICE).state()).isEqualTo(ChangeRequestState.SUBMITTED);
    }

    @Test
    void handlerCompletesLongRunningRequest() {
        when(executor.execute(any(), any())).thenReturn(new ExecutionResult(null, null, true));
        var request = new ChangeRequestCreateRequest("Rollout", null, ChangeRequestAction.ROLLOUT, null, null,
                "rollout-1", null, null, null, null, 1, null, null, null, null, null, null, null, null);
        var cr = service.create(request, CAROL);
        service.approve(cr.id(), null, ALICE);
        assertThat(store.get(cr.id()).state).isEqualTo(ChangeRequestState.EXECUTING);
        service.complete(cr.id(), true, null);
        assertThat(store.get(cr.id()).state).isEqualTo(ChangeRequestState.SUCCEEDED);
    }

    @Test
    void changeOfSeveralTargetsIsVisibleAndDecidableOnlyWithAccessToAllOfThem() {
        var other = UUID.randomUUID();
        org.mockito.Mockito.doReturn(new ResolvedTarget(null, null, "rollout-2", List.of(RESOURCE, other),
                List.of(UUID.randomUUID(), UUID.randomUUID()), null, null, null, null)).when(executor).resolve(any(), any());
        var request = new ChangeRequestCreateRequest("Rollout", null, ChangeRequestAction.ROLLOUT, null, null,
                "rollout-2", null, null, null, null, 1, null, null, null, null, null, null, null, null);
        var cr = service.create(request, CAROL);
        when(repository.findByStateInAndArchivedFalseOrderByCreatedAtDesc(any()))
                .thenAnswer(inv -> List.copyOf(store.values()));

        when(resourceAccess.readable(any(), any())).thenReturn(java.util.Set.of(RESOURCE));
        assertThatThrownBy(() -> service.get(cr.id(), ALICE)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> service.approve(cr.id(), null, ALICE)).isInstanceOf(ResponseStatusException.class);
        assertThat(service.list(ALICE, null, null, false, false)).isEmpty();

        when(resourceAccess.readable(any(), any())).thenReturn(java.util.Set.of(RESOURCE, other));
        assertThat(service.get(cr.id(), ALICE).id()).isEqualTo(cr.id());
        assertThat(service.list(ALICE, null, other, false, false)).extracting(c -> c.id()).containsExactly(cr.id());
        assertThat(service.approve(cr.id(), null, ALICE).state()).isEqualTo(ChangeRequestState.EXECUTING);
    }

    @Test
    void proposalsOfOtherFeaturesFollowTheSameRules() {
        var jwt = new JwtAuthenticationToken(Jwt.withTokenValue("token-agent").header("alg", "none").subject("agent")
                .claim("preferred_username", "agent").build(),
                List.of(new SimpleGrantedAuthority("ROLE_slm-agent")));
        var cr = service.propose(update(1, List.of()), jwt);
        assertThat(cr.state()).isEqualTo(ChangeRequestState.SUBMITTED);
        assertThat(cr.requester().type()).isEqualTo(RequesterType.AGENT);

        assertThat(service.withdraw(cr.id(), (org.springframework.security.core.Authentication) jwt).state())
                .isEqualTo(ChangeRequestState.WITHDRAWN);
    }

    @Test
    void raisingTheRiskClassDropsEarlierApprovals() {
        var cr = service.create(update(2, List.of()), CAROL);
        service.approve(cr.id(), null, ALICE);
        var raised = service.approve(cr.id(), new DecisionRequest("more risk", 3), BOB);
        assertThat(raised.state()).isEqualTo(ChangeRequestState.SUBMITTED);
        assertThat(raised.approvals()).extracting(a -> a.approverRef()).containsExactly("bob");
    }

    @Test
    void personsWithoutApproverRoleAndServiceAccountsCannotApprove() {
        var cr = service.create(update(1, List.of()), AGENT);
        assertThatThrownBy(() -> service.approve(cr.id(), null, DAVE)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.approve(cr.id(), null, SERVICE_ACCOUNT)).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void versionChangeIsDerivedByTheService() {
        var request = new ChangeRequestCreateRequest("Update", null, ChangeRequestAction.UPDATE, null,
                UUID.randomUUID(), null, null, null, UUID.randomUUID(), null, 1, null, null, null, null, null,
                List.of(new org.eclipse.slm.service_management.features.change_requests.api.Change("version", "x", "y"),
                        new org.eclipse.slm.service_management.features.change_requests.api.Change("timeout", "3", "5")),
                null, false);
        var cr = service.create(request, AGENT);
        assertThat(cr.changes()).extracting(c -> c.key() + "=" + c.newValue() + ":" + c.recordedBy())
                .containsExactly("version=" + request.toVersionId() + ":SLM", "timeout=5:REQUESTER");
    }

    @Test
    void jobResultCompletesTheRequest() {
        var cr = service.create(update(1, List.of()), AGENT);
        service.approve(cr.id(), null, ALICE);
        var jobId = UUID.randomUUID();
        store.get(cr.id()).jobIds.add(jobId.toString());

        service.onServiceOperationFinished(new ServiceOperationFinishedEvent(ServiceOperationType.UPDATE,
                UUID.randomUUID(), jobId.toString(), false, Instant.now(), null, null));

        assertThat(store.get(cr.id()).state).isEqualTo(ChangeRequestState.FAILED);
        assertThat(store.get(cr.id()).executionDetail).contains(jobId.toString());
    }

    @Test
    void systemChangeIsRecordedAsExecutingAndCompletedByItsJob() {
        var resourceId = UUID.randomUUID();
        var instanceId = UUID.randomUUID();
        var from = UUID.randomUUID();
        var to = UUID.randomUUID();

        var cr = service.recordStarted(new org.eclipse.slm.service_management.features.change_requests.api.spi
                .SystemChangeRequests.SystemChange(ChangeRequestAction.ROLLBACK, "Automatic rollback", "check failed",
                "rule:post-deployment-check", "system:post-deployment-check", "approver",
                new org.eclipse.slm.service_management.features.change_requests.api.Trigger("POST_DEPLOYMENT_CHECK",
                        "order-1"), null, resourceId, instanceId, UUID.randomUUID(), from, to, List.of("group-a")));

        assertThat(cr.type()).isEqualTo(org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestType.SYSTEM);
        assertThat(cr.state()).isEqualTo(ChangeRequestState.EXECUTING);
        assertThat(cr.requester().type()).isEqualTo(org.eclipse.slm.service_management.features.change_requests.api.RequesterType.SYSTEM);
        assertThat(cr.approvals()).singleElement().satisfies(a -> {
            assertThat(a.approverType()).isEqualTo(ApproverType.POLICY);
            assertThat(a.approverRef()).isEqualTo("rule:post-deployment-check");
        });
        assertThat(cr.executedOnBehalfOf()).isEqualTo("approver");
        assertThat(cr.affectedServiceInstanceIds()).containsExactly(instanceId);
        assertThat(cr.changes()).singleElement().satisfies(c -> {
            assertThat(c.oldValue()).isEqualTo(from.toString());
            assertThat(c.newValue()).isEqualTo(to.toString());
        });
        assertThat(service.executionOf(cr.id())).isPresent();

        service.onServiceOperationFinished(new ServiceOperationFinishedEvent(ServiceOperationType.ROLLBACK,
                instanceId, "job-9", true, Instant.now(), null, cr.id()));

        assertThat(store.get(cr.id()).state).isEqualTo(ChangeRequestState.SUCCEEDED);
    }

    @Test
    void noteAppendsToTheLogOnly() {
        var cr = service.create(update(1, List.of()), AGENT);
        var before = store.get(cr.id()).state;

        service.note(cr.id(), org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestEventType.JOB_GATE,
                "system", "GATE_WAITING: window closed");
        service.note(UUID.randomUUID(), org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestEventType.JOB_GATE,
                "system", "unknown change request is ignored");

        assertThat(store.get(cr.id()).state).isEqualTo(before);
        assertThat(store.get(cr.id()).log).anySatisfy(e -> assertThat(e.message()).isEqualTo("GATE_WAITING: window closed"));
    }

    @Test
    void jobOfTheChangeRequestCompletesItByItsId() {
        var cr = service.create(update(1, List.of()), AGENT);
        service.approve(cr.id(), null, ALICE);
        var instanceId = store.get(cr.id()).targetServiceInstanceId;

        // e.g. a job that waited for the production window: submitted later, under a job id the change request
        // does not know
        service.onServiceOperationFinished(new ServiceOperationFinishedEvent(ServiceOperationType.UPDATE,
                instanceId, UUID.randomUUID().toString(), true, Instant.now(), null, cr.id()));

        assertThat(store.get(cr.id()).state).isEqualTo(ChangeRequestState.SUCCEEDED);
    }

    @Test
    void foreignJobOnTheSameInstanceDoesNotCompleteTheChangeRequest() {
        var cr = service.create(update(1, List.of()), AGENT);
        service.approve(cr.id(), null, ALICE);
        var instanceId = store.get(cr.id()).targetServiceInstanceId;

        // an update that was already running (or a manual one) finishes while the job of the change request waits
        service.onServiceOperationFinished(new ServiceOperationFinishedEvent(ServiceOperationType.UPDATE,
                instanceId, UUID.randomUUID().toString(), true, Instant.now(), null, null));
        service.onServiceOperationFinished(new ServiceOperationFinishedEvent(ServiceOperationType.UPDATE,
                instanceId, UUID.randomUUID().toString(), false, Instant.now(), null, null));

        assertThat(store.get(cr.id()).state).isEqualTo(ChangeRequestState.EXECUTING);
    }

    @Test
    void failingExecutionMarksRequestFailed() {
        when(executor.execute(any(), any())).thenThrow(new ResponseStatusException(
                org.springframework.http.HttpStatus.CONFLICT, "Service instance has a running operation"));
        var cr = service.create(update(1, List.of()), AGENT);
        var result = service.approve(cr.id(), null, ALICE);
        assertThat(result.state()).isEqualTo(ChangeRequestState.FAILED);
        assertThat(result.executionDetail()).isEqualTo("Service instance has a running operation");
    }

    @Test
    void emergencyOnlyForAdminsAndNeedsReason() {
        var request = new ChangeRequestCreateRequest("Hotfix", "Line down", ChangeRequestAction.UPDATE, null,
                UUID.randomUUID(), null, null, null, UUID.randomUUID(), null, 2, null, null, null, null, null, null, null, null);
        assertThatThrownBy(() -> service.executeEmergency(request, ALICE)).isInstanceOf(AccessDeniedException.class);
        var cr = service.executeEmergency(request, ADMIN);
        assertThat(cr.state()).isEqualTo(ChangeRequestState.EXECUTING);
        assertThat(cr.approvals()).singleElement().satisfies(a -> assertThat(a.approverType()).isEqualTo(ApproverType.POLICY));
        assertThat(cr.reviewStatus()).isEqualTo(ReviewStatus.PENDING);
        assertThatThrownBy(() -> service.confirmReview(cr.id(), null, ADMIN)).isInstanceOf(AccessDeniedException.class);
        assertThat(service.confirmReview(cr.id(), "checked", ADMIN2).reviewStatus()).isEqualTo(ReviewStatus.CONFIRMED);
        assertThat(cr.type()).isEqualTo(org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestType.EMERGENCY);
    }

    @Test
    void approverRolesOfTheClassAreRequired() {
        var restricted = new RiskClass(1, "Param", null, 1, Set.of("shift-lead"), Set.of(), true, false);
        when(riskClassService.get(1)).thenReturn(restricted);
        when(riskClassService.find(1)).thenReturn(Optional.of(restricted));
        var cr = service.create(update(1, List.of()), AGENT);
        assertThatThrownBy(() -> service.approve(cr.id(), null, ALICE)).isInstanceOf(AccessDeniedException.class);
        var lead = caller("lead", "slm-user", "slm-operator", "shift-lead");
        assertThat(service.approve(cr.id(), null, lead).state()).isEqualTo(ChangeRequestState.EXECUTING);
    }

    // ------------------------------------------------------------------------------------------- execution watchdog

    private static final java.time.Duration GRACE = java.time.Duration.ofMinutes(5);
    private static final java.time.Duration TIMEOUT = java.time.Duration.ofHours(24);

    private ChangeRequest executing() {
        when(repository.findByState(ChangeRequestState.EXECUTING)).thenAnswer(inv -> store.values().stream()
                .filter(e -> e.state == ChangeRequestState.EXECUTING).toList());
        var cr = service.create(update(1, List.of()), AGENT);
        var approved = service.approve(cr.id(), null, ALICE);
        assertThat(approved.state()).isEqualTo(ChangeRequestState.EXECUTING);
        return approved;
    }

    private void status(org.eclipse.slm.service_management.features.change_requests.api.spi.ExecutionStatus status) {
        when(executor.executionStatus(any(), any())).thenReturn(Optional.ofNullable(status));
    }

    @Test
    void watchdogLeavesYoungAndRunningExecutionsAlone() {
        var cr = executing();
        status(org.eclipse.slm.service_management.features.change_requests.api.spi.ExecutionStatus.lost("gone"));
        clock.now = clock.now.plus(java.time.Duration.ofMinutes(1));
        assertThat(service.checkExecutions(GRACE, TIMEOUT)).isZero();
        assertThat(service.checkExecutions(GRACE, TIMEOUT)).isZero();
        verify(executor, org.mockito.Mockito.never()).executionStatus(any(), any());

        status(org.eclipse.slm.service_management.features.change_requests.api.spi.ExecutionStatus.running("job-1"));
        clock.now = clock.now.plus(java.time.Duration.ofHours(1));
        assertThat(service.checkExecutions(GRACE, TIMEOUT)).isZero();
        assertThat(service.checkExecutions(GRACE, TIMEOUT)).isZero();
        assertThat(service.get(cr.id(), ALICE).state()).isEqualTo(ChangeRequestState.EXECUTING);
    }

    @Test
    void watchdogFailsLostExecutionOnlyAtTheSecondCheck() {
        var cr = executing();
        status(org.eclipse.slm.service_management.features.change_requests.api.spi.ExecutionStatus.lost("no job"));
        clock.now = clock.now.plus(java.time.Duration.ofMinutes(10));

        assertThat(service.checkExecutions(GRACE, TIMEOUT)).isZero();
        assertThat(service.get(cr.id(), ALICE).state()).isEqualTo(ChangeRequestState.EXECUTING);

        assertThat(service.checkExecutions(GRACE, TIMEOUT)).isEqualTo(1);
        var failed = service.get(cr.id(), ALICE);
        assertThat(failed.state()).isEqualTo(ChangeRequestState.FAILED);
        assertThat(failed.executionDetail()).contains("lost").contains("no job");
    }

    @Test
    void watchdogForgetsSuspicionWhenTheJobShowsUpAgain() {
        var cr = executing();
        clock.now = clock.now.plus(java.time.Duration.ofMinutes(10));
        status(org.eclipse.slm.service_management.features.change_requests.api.spi.ExecutionStatus.lost("no job"));
        service.checkExecutions(GRACE, TIMEOUT);
        status(org.eclipse.slm.service_management.features.change_requests.api.spi.ExecutionStatus.running("job-1"));
        service.checkExecutions(GRACE, TIMEOUT);
        status(org.eclipse.slm.service_management.features.change_requests.api.spi.ExecutionStatus.lost("no job"));
        assertThat(service.checkExecutions(GRACE, TIMEOUT)).isZero();
        assertThat(service.get(cr.id(), ALICE).state()).isEqualTo(ChangeRequestState.EXECUTING);
    }

    @Test
    void watchdogTakesOverTheResultOfAFinishedJob() {
        var cr = executing();
        clock.now = clock.now.plus(java.time.Duration.ofMinutes(10));
        status(new org.eclipse.slm.service_management.features.change_requests.api.spi.ExecutionStatus(
                org.eclipse.slm.service_management.features.change_requests.api.spi.ExecutionStatus.Progress.SUCCEEDED,
                "job-2", "Job job-2 ended SUCCESSFUL"));
        service.checkExecutions(GRACE, TIMEOUT);
        assertThat(service.checkExecutions(GRACE, TIMEOUT)).isEqualTo(1);
        var done = service.get(cr.id(), ALICE);
        assertThat(done.state()).isEqualTo(ChangeRequestState.SUCCEEDED);
        assertThat(done.jobIds()).contains("job-1", "job-2");
    }

    @Test
    void watchdogFailsExecutionsBeyondTheTimeout() {
        var cr = executing();
        status(org.eclipse.slm.service_management.features.change_requests.api.spi.ExecutionStatus.running("job-1"));
        clock.now = clock.now.plus(TIMEOUT).plusSeconds(1);
        assertThat(service.checkExecutions(GRACE, TIMEOUT)).isEqualTo(1);
        var failed = service.get(cr.id(), ALICE);
        assertThat(failed.state()).isEqualTo(ChangeRequestState.FAILED);
        assertThat(failed.executionDetail()).contains("did not finish").contains("job-1");
    }

    @Test
    void watchdogLeavesExecutionsAloneWhoseHandlerDoesNotTell() {
        var cr = executing();
        status(null);
        clock.now = clock.now.plus(TIMEOUT).plusSeconds(1);
        assertThat(service.checkExecutions(GRACE, TIMEOUT)).isZero();
        assertThat(service.checkExecutions(GRACE, TIMEOUT)).isZero();
        assertThat(service.get(cr.id(), ALICE).state()).isEqualTo(ChangeRequestState.EXECUTING);
    }

    @Test
    void jobEndIsRetriedWhenTheStartIsRecordedConcurrently() {
        var cr = executing();
        var attempts = new java.util.concurrent.atomic.AtomicInteger();
        org.mockito.Mockito.doAnswer(inv -> {
            ChangeRequestEntity e = inv.getArgument(0);
            if (e.state == ChangeRequestState.SUCCEEDED && attempts.getAndIncrement() == 0) {
                // what the database does when the start of the job was saved in between: the copy is stale
                store.put(e.id, copyOf(e));
                throw new org.springframework.orm.ObjectOptimisticLockingFailureException(ChangeRequestEntity.class, e.id);
            }
            store.put(e.id, e);
            return e;
        }).when(repository).save(any());
        service.onServiceOperationFinished(new org.eclipse.slm.service_management.features.service_deployment.api
                .events.ServiceOperationFinishedEvent(
                org.eclipse.slm.service_management.features.service_deployment.api.events.ServiceOperationType.UPDATE,
                cr.targetServiceInstanceId(), "job-1", true, clock.now, "alice", cr.id()));
        assertThat(attempts.get()).isEqualTo(2);
        assertThat(service.get(cr.id(), ALICE).state()).isEqualTo(ChangeRequestState.SUCCEEDED);
    }

    /** A copy of the entity as it was still EXECUTING (another instance, as JPA would load it). */
    private static ChangeRequestEntity copyOf(ChangeRequestEntity e) {
        var copy = new ChangeRequestEntity(e.id);
        copy.title = e.title;
        copy.action = e.action;
        copy.type = e.type;
        copy.state = ChangeRequestState.EXECUTING;
        copy.createdAt = e.createdAt;
        copy.decidedAt = e.decidedAt;
        copy.riskClass = e.riskClass;
        copy.requesterSubject = e.requesterSubject;
        copy.requesterType = e.requesterType;
        copy.targetResourceId = e.targetResourceId;
        copy.targetServiceInstanceId = e.targetServiceInstanceId;
        copy.affectedResourceIds = new ArrayList<>(e.affectedResourceIds);
        copy.affectedServiceInstanceIds = new ArrayList<>(e.affectedServiceInstanceIds);
        copy.jobIds = new java.util.LinkedHashSet<>(e.jobIds);
        copy.approvals = new ArrayList<>(e.approvals);
        copy.log = new ArrayList<>(e.log.subList(0, e.log.size() - 1));
        copy.finishedAt = null;
        return copy;
    }

    // ------------------------------------------------------------------------------------- overdue emergency reviews

    @Test
    void overdueEmergencyReviewIsMarkedOnce() {
        when(repository.findByReviewStatusAndReviewDueAtBefore(any(), any())).thenAnswer(inv -> store.values().stream()
                .filter(e -> e.reviewStatus == inv.getArgument(0) && e.reviewDueAt != null
                        && e.reviewDueAt.isBefore(inv.getArgument(1))).toList());
        var request = new ChangeRequestCreateRequest("Hotfix", "Line down", ChangeRequestAction.UPDATE, null,
                UUID.randomUUID(), null, null, null, UUID.randomUUID(), null, 2, null, null, null, null, null, null, null, null);
        var cr = service.executeEmergency(request, ADMIN);

        assertThat(service.markOverdueReviews()).isZero();
        clock.now = clock.now.plus(ChangeRequestService.EMERGENCY_REVIEW_PERIOD).plusSeconds(1);
        assertThat(service.markOverdueReviews()).isEqualTo(1);
        assertThat(service.markOverdueReviews()).isZero();
        assertThat(service.get(cr.id(), ADMIN2).log()).filteredOn(l -> l.type() == ChangeRequestEventType.REVIEW_OVERDUE)
                .hasSize(1);
    }

    @Test
    void reviewsOfAutomaticApprovalsAreLeftToTheirPolicy() {
        when(repository.findByReviewStatusAndReviewDueAtBefore(any(), any())).thenAnswer(inv -> store.values().stream()
                .filter(e -> e.reviewStatus == inv.getArgument(0)).toList());
        var cr = executing();
        var entity = store.get(cr.id());
        entity.reviewStatus = ReviewStatus.PENDING;
        entity.reviewDueAt = clock.now.minusSeconds(1);
        assertThat(service.markOverdueReviews()).isZero();
    }

    @Test
    void overdueReviewOfALocalChangeIsMarkedOnce() {
        when(repository.findByReviewStatusAndReviewDueAtBefore(any(), any())).thenAnswer(inv -> store.values().stream()
                .filter(e -> e.reviewStatus == inv.getArgument(0)).toList());
        var entity = store.get(executing().id());
        entity.action = ChangeRequestAction.LOCAL_CHANGE;
        entity.reviewStatus = ReviewStatus.PENDING;
        entity.reviewDueAt = clock.now.minusSeconds(1);

        assertThat(service.markOverdueReviews()).isEqualTo(1);
        assertThat(service.markOverdueReviews()).isZero();
        assertThat(entity.log).filteredOn(l -> l.type() == ChangeRequestEventType.REVIEW_OVERDUE).hasSize(1);
    }

    // ------------------------------------------------------------------------------------------------- archiving

    private void archivableStore() {
        when(repository.findByStateInAndArchivedFalseOrderByCreatedAtDesc(any())).thenAnswer(inv -> store.values()
                .stream().filter(e -> !e.archived)
                .filter(e -> inv.<java.util.Collection<ChangeRequestState>>getArgument(0).contains(e.state))
                .sorted(java.util.Comparator.comparing((ChangeRequestEntity e) -> e.createdAt).reversed()).toList());
    }

    @Test
    void archiveByFilterArchivesOnlyFinalOnesBeforeTheGivenTimeAndLogsEachOne() {
        archivableStore();
        var old = service.create(update(1, List.of()), AGENT);
        service.withdraw(old.id(), ADMIN);
        var inReview = service.create(update(1, List.of()), AGENT);
        service.withdraw(inReview.id(), ADMIN);
        store.get(inReview.id()).reviewStatus = ReviewStatus.PENDING;
        clock.now = clock.now.plusSeconds(60);
        var cutoff = clock.now;
        clock.now = clock.now.plusSeconds(60);
        var recent = service.create(update(1, List.of()), AGENT);
        service.withdraw(recent.id(), ADMIN);
        var open = service.create(update(1, List.of()), AGENT);

        var result = service.archiveByFilter(new ChangeRequestService.ArchiveFilter(cutoff, null, null), false, ADMIN);

        assertThat(store.get(inReview.id()).archived).isFalse();
        assertThat(result).isEqualTo(new ChangeRequestService.ArchiveResult(1, 1));
        assertThat(store.get(old.id()).archived).isTrue();
        assertThat(store.get(recent.id()).archived).isFalse();
        assertThat(store.get(open.id()).archived).isFalse();
        assertThat(service.get(old.id(), ADMIN).log())
                .filteredOn(l -> l.type() == ChangeRequestEventType.RECORDED && "Archived".equals(l.message()))
                .hasSize(1);
        // a second run finds nothing and does not log again
        assertThat(service.archiveByFilter(new ChangeRequestService.ArchiveFilter(cutoff, null, null), false, ADMIN))
                .isEqualTo(new ChangeRequestService.ArchiveResult(0, 0));
    }

    @Test
    void archiveByFilterCanSelectStatesAndTargetAndDryRunChangesNothing() {
        archivableStore();
        var a = service.create(update(1, List.of()), AGENT);
        var b = service.create(update(1, List.of()), AGENT);
        service.withdraw(a.id(), ADMIN);
        service.withdraw(b.id(), ADMIN);
        clock.now = clock.now.plusSeconds(60);
        var all = new ChangeRequestService.ArchiveFilter(clock.now, null, null);

        assertThat(service.archiveByFilter(all, true, ADMIN)).isEqualTo(new ChangeRequestService.ArchiveResult(2, 0));
        assertThat(store.values()).noneMatch(e -> e.archived);

        var byTarget = new ChangeRequestService.ArchiveFilter(clock.now, null, store.get(a.id()).targetServiceInstanceId);
        assertThat(service.archiveByFilter(byTarget, false, ADMIN)).isEqualTo(new ChangeRequestService.ArchiveResult(1, 1));
        assertThat(store.get(a.id()).archived).isTrue();
        assertThat(store.get(b.id()).archived).isFalse();

        var failedOnly = new ChangeRequestService.ArchiveFilter(clock.now, Set.of(ChangeRequestState.FAILED), null);
        assertThat(service.archiveByFilter(failedOnly, false, ADMIN)).isEqualTo(new ChangeRequestService.ArchiveResult(0, 0));
        assertThat(store.get(b.id()).archived).isFalse();
    }

    @Test
    void archiveByFilterNeedsAnAdministratorATimeAndOnlyFinalStates() {
        var now = new ChangeRequestService.ArchiveFilter(clock.now, null, null);
        assertThatThrownBy(() -> service.archiveByFilter(now, false, ALICE)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.archiveByFilter(new ChangeRequestService.ArchiveFilter(null, null, null),
                false, ADMIN)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> service.archiveByFilter(new ChangeRequestService.ArchiveFilter(clock.now,
                Set.of(ChangeRequestState.SUBMITTED), null), false, ADMIN)).isInstanceOf(ResponseStatusException.class);
        verify(repository, never()).save(any());
    }

    // ---------------------------------------------------------------------------------------------------- paging

    @Test
    void listIsPaged() {
        when(repository.findByStateInAndArchivedFalseOrderByCreatedAtDesc(any())).thenAnswer(inv -> store.values()
                .stream().sorted(java.util.Comparator.comparing((ChangeRequestEntity e) -> e.createdAt).reversed())
                .toList());
        var ids = new ArrayList<UUID>();
        for (int i = 0; i < 5; i++) {
            clock.now = clock.now.plusSeconds(1);
            ids.add(0, service.create(update(1, List.of()), AGENT).id());
        }
        var first = service.list(ADMIN, null, null, false, false, 0, 2);
        assertThat(first.total()).isEqualTo(5);
        assertThat(first.items()).extracting(ChangeRequest::id).containsExactly(ids.get(0), ids.get(1));
        assertThat(service.list(ADMIN, null, null, false, false, 2, 2).items()).extracting(ChangeRequest::id)
                .containsExactly(ids.get(4));
        assertThat(service.list(ADMIN, null, null, false, false, 3, 2).items()).isEmpty();
        assertThatThrownBy(() -> service.list(ADMIN, null, null, false, false, -1, 2))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void openReviewsOfATargetIncludeRolloutsAffectingIt() {
        var instance = UUID.randomUUID();
        var single = new ChangeRequestEntity(UUID.randomUUID());
        single.targetServiceInstanceId = instance;
        var rollout = new ChangeRequestEntity(UUID.randomUUID());
        rollout.affectedServiceInstanceIds = new ArrayList<>(List.of(instance.toString()));
        var otherRollout = new ChangeRequestEntity(UUID.randomUUID());
        otherRollout.affectedServiceInstanceIds = new ArrayList<>(List.of(UUID.randomUUID().toString()));
        when(repository.findByTargetAndReviewStatus(instance, ReviewStatus.PENDING)).thenReturn(List.of(single));
        when(repository.findWithoutSingleTargetByReviewStatus(ReviewStatus.PENDING))
                .thenReturn(List.of(rollout, otherRollout));

        assertThat(service.findPendingReviewsByTarget(instance)).extracting(ChangeRequest::id)
                .containsExactly(single.id, rollout.id);
    }

    /** The limit of an agent's rollbacks per target counts its single changes; a rollout has its own approval. */
    @Test
    void rolloutsDoNotCountAsSingleChangesOfTheirTargets() {
        var instance = UUID.randomUUID();
        var rollout = new ChangeRequestEntity(UUID.randomUUID());
        rollout.affectedServiceInstanceIds = new ArrayList<>(List.of(instance.toString()));
        rollout.createdAt = clock.now;
        store.put(rollout.id, rollout);
        assertThat(service.findByTarget(instance, Set.of(), null)).isEmpty();
    }

    @Test
    void executionScopeIsBoundToActionVersionAndChannel() {
        var captured = new java.util.concurrent.atomic.AtomicReference<
                org.eclipse.slm.service_management.features.change_requests.api.guard.ChangeRequestExecutionScope.Execution>();
        when(executor.execute(any(), any())).thenAnswer(inv -> {
            captured.set(org.eclipse.slm.service_management.features.change_requests.api.guard
                    .ChangeRequestExecutionScope.current().orElseThrow());
            return new ExecutionResult(UUID.randomUUID(), "job-1");
        });
        var jwt = Jwt.withTokenValue("token-agent").header("alg", "none").subject("agent")
                .claim("preferred_username", "agent").claim("azp", "mcp-server").build();
        var agent = Caller.of(new JwtAuthenticationToken(jwt, Stream.of("slm-user", "slm-agent")
                .map(r -> new SimpleGrantedAuthority("ROLE_" + r)).toList()));
        var request = update(1, List.of());
        var cr = service.create(request, agent);
        service.approve(cr.id(), null, ALICE);

        assertThat(captured.get().action()).isEqualTo(ChangeRequestAction.UPDATE);
        assertThat(captured.get().toVersionId()).isEqualTo(request.toVersionId());
        assertThat(captured.get().requestedVia()).isEqualTo("mcp-server");
    }

    @Test
    void foreignChangeRequestsRevealNoState() {
        var cr = service.create(update(1, List.of()), AGENT);
        service.approve(cr.id(), null, ALICE);   // EXECUTING now
        when(resourceAccess.mayRead(any(), any())).thenReturn(false);

        // without read access every action says "not found", never "is EXECUTING" or "forbidden"
        assertThatThrownBy(() -> service.approve(cr.id(), null, BOB)).isInstanceOf(ResponseStatusException.class)
                .satisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode().value()).isEqualTo(404));
        assertThatThrownBy(() -> service.reject(cr.id(), null, BOB)).isInstanceOf(ResponseStatusException.class)
                .satisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode().value()).isEqualTo(404));
        assertThatThrownBy(() -> service.confirmReview(cr.id(), null, BOB)).isInstanceOf(ResponseStatusException.class)
                .satisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode().value()).isEqualTo(404));
        assertThatThrownBy(() -> service.withdraw(cr.id(), BOB)).isInstanceOf(ResponseStatusException.class)
                .satisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode().value()).isEqualTo(404));
        assertThatThrownBy(() -> service.execute(cr.id(), BOB)).isInstanceOf(ResponseStatusException.class)
                .satisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode().value()).isEqualTo(404));

        // with read access the real reason
        when(resourceAccess.mayRead(any(), any())).thenReturn(true);
        assertThatThrownBy(() -> service.approve(cr.id(), null, BOB)).isInstanceOf(ResponseStatusException.class)
                .satisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode().value()).isEqualTo(409));
        assertThatThrownBy(() -> service.withdraw(cr.id(), BOB)).isInstanceOf(AccessDeniedException.class);
    }
}
