package org.eclipse.slm.service_management.features.change_requests.impl;

import org.eclipse.slm.resource_management.common.change_plans.ResourceChangePlanOutcome;
import org.eclipse.slm.common.keycloak.config.KeycloakAdminClient;
import org.eclipse.slm.common.keycloak.config.KeycloakUserAccess;
import org.eclipse.slm.resource_management.common.change_plans.ResourceChangePlan;
import org.eclipse.slm.resource_management.common.change_plans.ResourceChangePlanStatus;
import org.eclipse.slm.resource_management.common.jobguard.ResourceJobKind;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeControlSettings;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequest;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestAction;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestCreateRequest;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestState;
import org.eclipse.slm.service_management.features.change_requests.api.RecordedBy;
import org.eclipse.slm.service_management.features.change_requests.api.RequesterType;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ApprovalPolicyEvaluator;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ApprovalValidity;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ChangeRequestActionHandler;
import org.eclipse.slm.service_management.features.change_requests.impl.ResourceChangePlans.PlanRef;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Collection;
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
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Change requests for changes the resource management plans and carries out. */
class ResourceChangeRequestsTest {

    private static final Duration GRACE = Duration.ofMinutes(5);
    private static final Duration TIMEOUT = Duration.ofHours(24);
    private static final PlanRef REF = new PlanRef("resource-job", "7");

    private final UUID device = UUID.randomUUID();
    private final UUID device2 = UUID.randomUUID();
    private final Map<UUID, ChangeRequestEntity> store = new HashMap<>();
    private final ResourceChangePlans plans = mock(ResourceChangePlans.class);
    private final KeycloakAdminClient keycloak = mock(KeycloakAdminClient.class);
    private Instant now = Instant.parse("2026-12-22T10:00:00Z");
    private String revoked;
    private ChangeRequestService service;

    private final Caller alice = caller("alice", null, "slm-user", "slm-operator", "slm-approver");
    private final Caller bob = caller("bob", null, "slm-user", "slm-operator", "slm-approver");
    private final Caller agent = caller("agent", null, "slm-user", "slm-agent");
    private final Caller admin = caller("admin", null, "slm-user", "slm-operator", "slm-admin");
    private final Caller resourceManagement = caller("rm", "resource_management", "slm-user", "slm-system");

    private static Caller caller(String subject, String client, String... roles) {
        var jwt = Jwt.withTokenValue("token").header("alg", "none").subject(subject)
                .claim("preferred_username", client == null ? subject : "service-account-" + client)
                .claim("azp", client == null ? "ui" : client).claim("groups", List.of()).build();
        return Caller.of(new JwtAuthenticationToken(jwt,
                Stream.of(roles).map(r -> new SimpleGrantedAuthority("ROLE_" + r)).toList()));
    }

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        var repository = mock(ChangeRequestJpaRepository.class);
        when(repository.save(any())).thenAnswer(inv -> {
            ChangeRequestEntity e = inv.getArgument(0);
            store.put(e.id, e);
            return e;
        });
        when(repository.findById(any())).thenAnswer(inv -> Optional.ofNullable(store.get(inv.<UUID>getArgument(0))));
        when(repository.findByState(any())).thenAnswer(inv -> store.values().stream()
                .filter(e -> e.state == inv.getArgument(0)).toList());
        when(repository.findByStateInOrderByCreatedAtDesc(any())).thenAnswer(inv -> store.values().stream()
                .filter(e -> inv.<Collection<ChangeRequestState>>getArgument(0).contains(e.state)).toList());
        when(repository.findByTargetRefAndStateIn(any(), any())).thenAnswer(inv -> store.values().stream()
                .filter(e -> inv.getArgument(0).equals(e.targetRef))
                .filter(e -> inv.<Collection<ChangeRequestState>>getArgument(1).contains(e.state)).toList());

        var riskClasses = mock(RiskClassService.class);
        when(riskClasses.get(any(Integer.class))).thenAnswer(inv -> RiskClassService.DEFAULTS.get(inv.getArgument(0)));
        when(riskClasses.find(any(Integer.class)))
                .thenAnswer(inv -> Optional.of(RiskClassService.DEFAULTS.get(inv.<Integer>getArgument(0))));
        var changeControl = mock(ChangeControlService.class);
        when(changeControl.getSettings()).thenReturn(new ChangeControlSettings(true, true, 1, 72, 1));
        var access = mock(ResourceAccess.class);
        when(access.mayRead(any(), any())).thenAnswer(inv -> !"rm".equals(inv.<Caller>getArgument(0).subject()));
        when(access.readable(any(), any())).thenAnswer(inv -> Set.copyOf(inv.<Collection<UUID>>getArgument(1)));

        ObjectProvider<ApprovalPolicyEvaluator> evaluators = mock(ObjectProvider.class);
        when(evaluators.orderedStream()).thenAnswer(inv -> Stream.of(new RiskClassApprovalEvaluator()));
        ObjectProvider<ChangeRequestActionHandler> handlers = mock(ObjectProvider.class);
        var handler = new ResourceChangeActionHandler(plans, keycloak,
                ResourceChangeActionHandler.DEFAULT_RESOURCE_MANAGEMENT_CLIENT_ID);
        when(handlers.orderedStream()).thenAnswer(inv -> Stream.of(handler));
        var clock = new Clock() {
            @Override public ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(ZoneId zone) { return this; }
            @Override public Instant instant() { return now; }
        };
        service = new ChangeRequestService(repository, riskClasses, changeControl,
                new RiskClassApproverResolver(riskClasses), evaluators, handlers, access,
                mock(ApplicationEventPublisher.class), clock);
        service.setSystemAuthentication(() -> resourceManagement.jwt());
        ObjectProvider<ApprovalValidity> validity = mock(ObjectProvider.class);
        when(validity.orderedStream()).thenAnswer(inv ->
                Stream.<ApprovalValidity>of(cr -> Optional.ofNullable(revoked)));
        service.setApprovalValidity(validity);

        plan("alice", ResourceJobKind.CAPABILITY_INSTALL, null, "hash", device);
        when(plans.status(REF)).thenReturn(Optional.of(ResourceChangePlanStatus.running(null)));
        when(plans.start(any(), any())).thenReturn(true);
        when(plans.end(any(), any(), any(), any())).thenReturn(true);
        when(plans.executableBy(any(), any())).thenAnswer(inv -> Set.copyOf(inv.<Collection<UUID>>getArgument(1)));
        userHas("alice", "slm-user", "slm-operator");
    }

    private void plan(String requester, ResourceJobKind kind, Instant scheduledAt, String hash, UUID... resources) {
        when(plans.plan(REF)).thenReturn(Optional.of(new ResourceChangePlan("resource-job", "7", "Install", requester,
                kind, Stream.of(resources).map(id -> new ResourceChangePlan.Item(id, "Docker", "d-1", "27", "28"))
                .toList(), scheduledAt, hash)));
    }

    private void userHas(String user, String... roles) {
        when(keycloak.getUserAccess(user))
                .thenReturn(Optional.of(new KeycloakUserAccess(user, Set.of(roles), Set.of())));
    }

    private static ChangeRequestCreateRequest request(ChangeRequestAction action, String targetRef) {
        return new ChangeRequestCreateRequest("Install Docker", "Needed", action, null, null, targetRef, null, null,
                null, null, null, null, null, null, null, null, null, null, null);
    }

    private ChangeRequest propose(Caller caller) {
        return service.create(request(ChangeRequestAction.RESOURCE_JOB, "resource-job:7"), caller);
    }

    private ChangeRequestState stateOf(ChangeRequest changeRequest) {
        return store.get(changeRequest.id()).state;
    }

    private static void assertStatus(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, HttpStatus status) {
        assertThatThrownBy(call).isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(status));
    }

    @Test
    void approvedPlanIsStartedAfterTheExecutionIsSaved() {
        var cr = propose(alice);
        assertThat(cr.state()).isEqualTo(ChangeRequestState.SUBMITTED);
        assertThat(cr.targetResourceId()).isEqualTo(device);
        assertThat(cr.changes()).singleElement().satisfies(change -> {
            assertThat(change.key()).isEqualTo("resource." + device + ".CAPABILITY_INSTALL");
            assertThat(change.oldValue()).isEqualTo("27");
            assertThat(change.newValue()).isEqualTo("Docker 28");
            assertThat(change.recordedBy()).isEqualTo(RecordedBy.SLM);
        });
        assertThat(service.resourceChangeApproval(cr.id()).executing()).isFalse();
        // the resource management may ask for the approval as soon as it is told to start
        when(plans.start(REF, cr.id())).thenAnswer(inv -> {
            assertThat(service.resourceChangeApproval(cr.id()))
                    .isEqualTo(new ResourceChangeApproval(cr.id(), "resource-job:7", "hash", true, false));
            return true;
        });

        assertThat(service.approve(cr.id(), null, bob).state()).isEqualTo(ChangeRequestState.EXECUTING);

        verify(plans).start(REF, cr.id());
        verify(plans, never()).end(any(), any(), any(), any());
    }

    @Test
    void onlyThePlannerProposesAndWithTheRightAction() {
        assertStatus(() -> propose(bob), HttpStatus.NOT_FOUND);
        assertStatus(() -> propose(admin), HttpStatus.NOT_FOUND);
        assertStatus(() -> service.create(request(ChangeRequestAction.FIRMWARE_UPDATE, "resource-job:7"), alice),
                HttpStatus.BAD_REQUEST);
        for (var ref : new String[] {null, "7", ":7", "resource-job:"}) {
            assertStatus(() -> service.create(request(ChangeRequestAction.RESOURCE_JOB, ref), alice),
                    HttpStatus.BAD_REQUEST);
        }
        when(plans.status(REF)).thenReturn(Optional.of(ResourceChangePlanStatus.canceled(null)));
        assertStatus(() -> propose(alice), HttpStatus.CONFLICT);
        assertThat(store).isEmpty();
    }

    @Test
    void agentsProposeButNeverApprove() {
        plan("agent", ResourceJobKind.CLUSTER_SCALE, null, "hash", device, device2);
        var cr = propose(agent);
        assertThat(cr.requester().type()).isEqualTo(RequesterType.AGENT);
        assertThat(cr.targetResourceId()).isNull();
        assertThat(store.get(cr.id()).affectedResourceIds).hasSize(2);
        assertThatThrownBy(() -> service.approve(cr.id(), null, agent)).isInstanceOf(AccessDeniedException.class);
        assertThat(service.approve(cr.id(), null, alice).state()).isEqualTo(ChangeRequestState.EXECUTING);
    }

    @Test
    void oneOpenChangeRequestPerPlan() {
        var first = propose(alice);
        assertThat(propose(alice).id()).isEqualTo(first.id());
        assertStatus(() -> propose(bob), HttpStatus.NOT_FOUND);
        service.reject(first.id(), null, bob);
        assertThat(propose(alice).id()).isNotEqualTo(first.id());
    }

    @Test
    void resourceManagementProposesForTheCreatorOfARule() {
        var cr = propose(resourceManagement);
        assertThat(cr.requester().subject()).isEqualTo("alice");
        assertThat(cr.requester().type()).isEqualTo(RequesterType.SYSTEM);
        assertThat(cr.state()).isEqualTo(ChangeRequestState.SUBMITTED);
        assertThatThrownBy(() -> service.approve(cr.id(), null, alice)).isInstanceOf(AccessDeniedException.class);
        assertThat(service.approve(cr.id(), null, bob).state()).isEqualTo(ChangeRequestState.EXECUTING);
    }

    @Test
    void noProposalForAPersonWithoutTheRights() {
        userHas("alice", "slm-user");
        assertThatThrownBy(() -> propose(resourceManagement)).isInstanceOf(AccessDeniedException.class);
        userHas("alice", "slm-user", "slm-operator", "slm-agent");
        assertThatThrownBy(() -> propose(resourceManagement)).isInstanceOf(AccessDeniedException.class);
        when(keycloak.getUserAccess("alice")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> propose(resourceManagement)).isInstanceOf(AccessDeniedException.class);
        userHas("alice", "slm-user", "slm-operator");
        org.mockito.Mockito.doReturn(Set.of()).when(plans).executableBy(eq("alice"), any());
        assertThatThrownBy(() -> propose(resourceManagement)).isInstanceOf(AccessDeniedException.class);
        // another service, or a person with the client id only
        assertStatus(() -> propose(caller("sm", "service-management", "slm-user", "slm-system")), HttpStatus.NOT_FOUND);
        assertStatus(() -> propose(caller("eve", "resource_management", "slm-user", "slm-admin")), HttpStatus.NOT_FOUND);
        assertThat(store).isEmpty();
    }

    @Test
    void changedPlanIsNotStarted() {
        var cr = propose(alice);
        plan("alice", ResourceJobKind.CAPABILITY_INSTALL, null, "other", device);
        assertThat(service.approve(cr.id(), null, bob).state()).isEqualTo(ChangeRequestState.FAILED);
        verify(plans, never()).start(any(), any());
        verify(plans).end(eq(REF), eq(cr.id()), eq(ResourceChangePlanOutcome.FAILED), contains("content"));
    }

    @Test
    void rejectedWithdrawnAndFailedChangeRequestsEndThePlan() {
        var rejected = propose(alice);
        service.reject(rejected.id(), null, bob);
        verify(plans).end(REF, rejected.id(), ResourceChangePlanOutcome.REJECTED, "Change request rejected");
        var withdrawn = propose(alice);
        service.withdraw(withdrawn.id(), alice);
        verify(plans).end(REF, withdrawn.id(), ResourceChangePlanOutcome.WITHDRAWN, "Change request withdrawn");
        var failed = propose(alice);
        when(plans.start(any(), any())).thenThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "down"));
        assertThat(service.approve(failed.id(), null, bob).state()).isEqualTo(ChangeRequestState.FAILED);
        verify(plans).end(REF, failed.id(), ResourceChangePlanOutcome.FAILED, "Change request failed: down");
    }

    @Test
    void planThatCouldNotBeEndedIsEndedLater() {
        var cr = propose(alice);
        doThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE)).when(plans).end(any(), any(), any(), any());
        assertThat(service.reject(cr.id(), null, bob).state()).isEqualTo(ChangeRequestState.REJECTED);
        service.checkPlannedChanges();
        org.mockito.Mockito.doReturn(true).when(plans).end(any(), any(), any(), any());
        service.checkPlannedChanges();
        service.checkPlannedChanges();
        verify(plans, times(3)).end(REF, cr.id(), ResourceChangePlanOutcome.REJECTED, "Change request rejected");
    }

    @Test
    void planThatRefusesToEndIsAskedTwice() {
        var cr = propose(alice);
        doThrow(new ResponseStatusException(HttpStatus.CONFLICT)).when(plans).end(any(), any(), any(), any());
        service.reject(cr.id(), null, bob);
        for (int i = 0; i < 3; i++) {
            service.checkPlannedChanges();
        }
        verify(plans, times(2)).end(REF, cr.id(), ResourceChangePlanOutcome.REJECTED, "Change request rejected");
    }

    @Test
    void canceledPlanCannotBeApprovedAndIsWithdrawn() {
        var cr = propose(alice);
        when(plans.status(REF)).thenReturn(Optional.of(ResourceChangePlanStatus.canceled("by alice")));
        assertStatus(() -> service.approve(cr.id(), null, bob), HttpStatus.CONFLICT);
        assertThat(store.get(cr.id()).approvals).isEmpty();
        assertThat(service.checkPlannedChanges()).isZero();
        assertThat(service.checkPlannedChanges()).isEqualTo(1);
        assertThat(stateOf(cr)).isEqualTo(ChangeRequestState.WITHDRAWN);
        assertThat(store.get(cr.id()).executionDetail).contains("CANCELED: by alice");
    }

    @Test
    void openChangeRequestStaysWhileThePlanWaitsOrIsUnknown() {
        var cr = propose(alice);
        service.checkPlannedChanges();
        when(plans.status(REF)).thenThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE));
        service.checkPlannedChanges();
        service.checkPlannedChanges();
        assertThat(stateOf(cr)).isEqualTo(ChangeRequestState.SUBMITTED);
    }

    @Test
    void resultOfThePlanCountsAtOnceAndThereIsNoTimeout() {
        var cr = propose(alice);
        service.approve(cr.id(), null, bob);
        now = now.plus(Duration.ofDays(20));
        assertThat(service.checkExecutions(GRACE, TIMEOUT)).isZero();
        assertThat(service.resourceChangeApproval(cr.id()).executing()).isTrue();   // the approval was used in time
        when(plans.status(REF)).thenReturn(Optional.of(ResourceChangePlanStatus.succeeded()));
        assertThat(service.checkExecutions(GRACE, TIMEOUT)).isEqualTo(1);
        assertThat(stateOf(cr)).isEqualTo(ChangeRequestState.SUCCEEDED);
        assertThat(service.resourceChangeApproval(cr.id()).executing()).isFalse();
        verify(plans, never()).end(any(), any(), any(), any());
    }

    @Test
    void failedCanceledAndLostPlansFailTheChangeRequest() {
        for (var status : List.of(ResourceChangePlanStatus.failed("2 of 5 devices"),
                ResourceChangePlanStatus.canceled("by alice"))) {
            when(plans.status(REF)).thenReturn(Optional.of(ResourceChangePlanStatus.running(null)));
            var cr = propose(alice);
            service.approve(cr.id(), null, bob);
            when(plans.status(REF)).thenReturn(Optional.of(status));
            assertThat(service.checkExecutions(GRACE, TIMEOUT)).isEqualTo(1);
            assertThat(stateOf(cr)).isEqualTo(ChangeRequestState.FAILED);
            assertThat(store.get(cr.id()).executionDetail).endsWith(status.detail());
        }
        when(plans.status(REF)).thenReturn(Optional.of(ResourceChangePlanStatus.running(null)));
        var lost = propose(alice);
        service.approve(lost.id(), null, bob);
        when(plans.status(REF)).thenReturn(Optional.empty());
        assertThat(service.checkExecutions(GRACE, TIMEOUT)).isZero();
        assertThat(service.checkExecutions(GRACE, TIMEOUT)).isEqualTo(1);
        assertThat(stateOf(lost)).isEqualTo(ChangeRequestState.FAILED);
    }

    @Test
    void revokedApprovalStopsTheRestOfThePlan() {
        var cr = propose(alice);
        service.approve(cr.id(), null, bob);
        revoked = "autonomy switched off";
        assertThat(service.resourceChangeApproval(cr.id()))
                .isEqualTo(new ResourceChangeApproval(cr.id(), null, null, false, false));
        assertThat(stateOf(cr)).isEqualTo(ChangeRequestState.FAILED);
        verify(plans).end(REF, cr.id(), ResourceChangePlanOutcome.FAILED, "Change request failed: autonomy switched off");
    }

    @Test
    void validityCountsFromThePlannedStart() {
        var start = now.plus(Duration.ofDays(10));
        plan("alice", ResourceJobKind.CAPABILITY_INSTALL, start, "hash", device);
        var cr = propose(alice);
        service.approve(cr.id(), null, bob);
        assertThat(store.get(cr.id()).approvalExpiresAt).isEqualTo(start.plus(Duration.ofHours(72)));
        now = start.plus(Duration.ofHours(71));
        assertThat(service.resourceChangeApproval(cr.id()).executing()).isTrue();
    }

    @Test
    void emergencyStartsAtOnceButNotNextToAnOpenChangeRequest() {
        plan("admin", ResourceJobKind.FIRMWARE_UPDATE, null, "hash", device);
        var request = request(ChangeRequestAction.FIRMWARE_UPDATE, "resource-job:7");
        var open = service.create(request, admin);
        assertStatus(() -> service.executeEmergency(request, admin), HttpStatus.CONFLICT);
        service.withdraw(open.id(), admin);
        var emergency = service.executeEmergency(request, admin);
        assertThat(emergency.state()).isEqualTo(ChangeRequestState.EXECUTING);
        assertThat(service.resourceChangeApproval(emergency.id()).emergency()).isTrue();
    }

    @Test
    void unknownChangeRequestPermitsNothing() {
        assertThat(service.resourceChangeApproval(UUID.randomUUID()).executing()).isFalse();
    }

    @Test
    void firmwareUpdateTellsTheVersionsPerDevice() {
        plan("alice", ResourceJobKind.FIRMWARE_UPDATE, null, "hash", device, device2);
        var handler = new ResourceChangeActionHandler(plans, keycloak,
                ResourceChangeActionHandler.DEFAULT_RESOURCE_MANAGEMENT_CLIENT_ID);
        var cr = service.create(request(ChangeRequestAction.FIRMWARE_UPDATE, "resource-job:7"), alice);

        assertThat(handler.perTargetChanges(cr)).get().satisfies(changes -> {
            assertThat(changes.action()).isEqualTo(ChangeRequestAction.FIRMWARE_UPDATE);
            assertThat(changes.targets()).containsExactly(
                    ChangeRequestActionHandler.TargetChange.ofFirmware(device, "27", "28"),
                    ChangeRequestActionHandler.TargetChange.ofFirmware(device2, "27", "28"));
        });

        // not the plan the change request was submitted for
        plan("alice", ResourceJobKind.FIRMWARE_UPDATE, null, "other", device, device2);
        assertThat(handler.perTargetChanges(cr)).isEmpty();
    }

    @Test
    void otherJobsTellNoVersions() {
        var handler = new ResourceChangeActionHandler(plans, keycloak,
                ResourceChangeActionHandler.DEFAULT_RESOURCE_MANAGEMENT_CLIENT_ID);
        assertThat(handler.perTargetChanges(propose(alice))).isEmpty();
    }
}
