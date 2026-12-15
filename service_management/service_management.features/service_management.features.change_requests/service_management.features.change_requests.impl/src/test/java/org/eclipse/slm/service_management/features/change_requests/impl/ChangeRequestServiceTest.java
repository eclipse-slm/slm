package org.eclipse.slm.service_management.features.change_requests.impl;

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
    private ChangeRequestExecutor executor;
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
        when(changeControlService.getSettings()).thenAnswer(inv -> new ChangeControlSettings(true, executeOnApproval, defaultRiskClass));

        executor = mock(ChangeRequestExecutor.class);
        when(executor.execute(any(), any())).thenReturn(new ChangeRequestExecutor.Result(UUID.randomUUID(), "job-1"));
        org.mockito.Mockito.doAnswer(inv -> {
            ChangeRequestEntity e = inv.getArgument(0);
            e.targetResourceId = RESOURCE;
            return null;
        }).when(executor).resolveTarget(any(), any(), any());

        resourceAccess = mock(ResourceAccess.class);
        when(resourceAccess.mayRead(any(), any())).thenReturn(true);

        ObjectProvider<ApprovalPolicyEvaluator> provider = mock(ObjectProvider.class);
        when(provider.orderedStream()).thenAnswer(inv -> Stream.concat(evaluators.stream(),
                Stream.of(new RiskClassApprovalEvaluator())));

        service = new ChangeRequestService(repository, riskClassService, changeControlService,
                new RiskClassApproverResolver(riskClassService), provider, executor, resourceAccess,
                mock(ApplicationEventPublisher.class));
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
                ChangeRequestAction.UPDATE, null, UUID.randomUUID(), null, null, UUID.randomUUID(), null, riskClass,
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
    void rollbackProposedByAgentOrPersonNeedsApproval() {
        var request = new ChangeRequestCreateRequest("Back to 1.0.0", null, ChangeRequestAction.ROLLBACK, null,
                UUID.randomUUID(), null, null, UUID.randomUUID(), null, 2, null, null, null, null, null, null, null, null);
        assertThat(service.create(request, AGENT).state()).isEqualTo(ChangeRequestState.SUBMITTED);
        assertThat(service.create(request, ALICE).state()).isEqualTo(ChangeRequestState.SUBMITTED);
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
                UUID.randomUUID(), null, null, UUID.randomUUID(), null, 1, null, null, null, null, null,
                List.of(new org.eclipse.slm.service_management.features.change_requests.api.Change("version", "x", "y"),
                        new org.eclipse.slm.service_management.features.change_requests.api.Change("timeout", "3", "5")),
                null, false);
        org.mockito.Mockito.doAnswer(inv -> {
            ChangeRequestEntity e = inv.getArgument(0);
            e.targetResourceId = RESOURCE;
            e.toVersionId = request.toVersionId();
            return null;
        }).when(executor).resolveTarget(any(), any(), any());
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
                UUID.randomUUID(), jobId.toString(), false, Instant.now(), null));

        assertThat(store.get(cr.id()).state).isEqualTo(ChangeRequestState.FAILED);
        assertThat(store.get(cr.id()).executionDetail).contains(jobId.toString());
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
                UUID.randomUUID(), null, null, UUID.randomUUID(), null, 2, null, null, null, null, null, null, null, null);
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
}
