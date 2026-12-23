package org.eclipse.slm.resource_management.features.production_windows.jobs;

import org.eclipse.slm.resource_management.common.change_plans.ResourceChangePlanOutcome;
import org.eclipse.slm.resource_management.common.jobguard.DelayedJobToken;
import org.eclipse.slm.common.access.AccessControlService;
import org.eclipse.slm.common.access.AccessMode;
import org.eclipse.slm.common.keycloak.config.KeycloakAdminClient;
import org.eclipse.slm.common.keycloak.config.KeycloakUserAccess;
import org.eclipse.slm.resource_management.common.change_plans.ResourceChangePlan;
import org.eclipse.slm.resource_management.common.change_plans.ResourceChangePlanStatus;
import org.eclipse.slm.resource_management.common.jobguard.ChangeControlClient;
import org.eclipse.slm.resource_management.common.jobguard.RequesterRights;
import org.eclipse.slm.resource_management.common.jobguard.ResourceChangeApprovals;
import org.eclipse.slm.resource_management.common.jobguard.ResourceJobKind;
import org.eclipse.slm.resource_management.common.jobguard.ResourceOperation;
import org.eclipse.slm.resource_management.common.jobguard.ResourceUnderChangeControlException;
import org.eclipse.slm.resource_management.common.production_windows.ProductionWindowState;
import org.eclipse.slm.resource_management.features.production_windows.ProductionWindows;
import org.eclipse.slm.resource_management.features.production_windows.ProductionWindowsTestApplication;
import org.eclipse.slm.vault.client.VaultClient;
import org.eclipse.slm.vault.testing.VaultTestContainer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

/** Gate and runner against the real database. */
@DataJpaTest
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ContextConfiguration(classes = ProductionWindowsTestApplication.class)
@Testcontainers
class GatedResourceJobJpaTest {

    @Container
    private static final VaultTestContainer VAULT = new VaultTestContainer();
    private static VaultClient vault;

    @Autowired
    private GatedResourceJobJpaRepository repository;

    @Autowired
    private JdbcTemplate jdbc;

    private GatedResourceJobPayloads payloads;

    private final ProductionWindows windows = mock(ProductionWindows.class);
    private final ChangeControlClient changeControl = mock(ChangeControlClient.class);
    private final List<String> started = new ArrayList<>();
    private RuntimeException startFailure;
    private DelayedJobToken startedWith;
    private boolean keycloakDown;
    private ResourceChangeApprovals.Approval approval = ResourceChangeApprovals.Approval.EXECUTING;
    private String askedFor;
    private final ResourceChangeApprovals approvals = (id, targetRef, hash) -> {
        askedFor = targetRef;
        if (approval == null) {
            throw new IllegalStateException("service management not reachable");
        }
        return approval;
    };
    private final org.eclipse.slm.notification_service.messaging.NotificationMessageSender notifications =
            mock(org.eclipse.slm.notification_service.messaging.NotificationMessageSender.class);
    private final JwtAuthenticationToken serviceAccount = new JwtAuthenticationToken(Jwt.withTokenValue("sa")
            .header("alg", "none").subject("resource-management").claim("groups", List.of()).build(), List.of(), "sa");
    private final UUID cluster = UUID.randomUUID();
    private final UUID member = UUID.randomUUID();
    private final UUID profile = UUID.randomUUID();
    private final JwtAuthenticationToken user = new JwtAuthenticationToken(Jwt.withTokenValue("t")
            .header("alg", "none").subject("user-1").claim("groups", List.of()).build(), List.of(), "user");
    private final KeycloakAdminClient keycloak = mock(KeycloakAdminClient.class);
    private final AccessControlService access = mock(AccessControlService.class);
    private final RequesterRights rights = new RequesterRights(keycloak, access);
    private ResourceJobGate gate;
    private GatedResourceJobRunner runner;
    private ResourceJobChangePlans plans;

    @BeforeAll
    static void createSecretsEngine() {
        vault = VAULT.getVaultAdminClient();
        vault.kv(GatedResourceJobPayloads.VAULT_ENGINE).createKvSecretEngine();
    }

    @BeforeEach
    void setUp() {
        payloads = spy(new GatedResourceJobPayloads(vault));
        gate = new ResourceJobGate(windows, repository, JsonMapper.builder().build(),
                new GatedResourceJobNotifications(notifications), rights, changeControl, approvals, payloads);
        var handler = new GatedResourceJobHandler() {
            @Override
            public Set<ResourceJobKind> kinds() {
                return Set.of(ResourceJobKind.CLUSTER_SCALE);
            }

            @Override
            public ResourceChangePlanStatus result(GatedResourceJob job) {
                return "reference".equals(job.getReference()) ? ResourceChangePlanStatus.succeeded()
                        : ResourceChangePlanStatus.failed(null);
            }

            @Override
            public String start(GatedResourceJob job, DelayedJobToken token) {
                if (startFailure != null) {
                    throw startFailure;
                }
                started.add(job.getPayload());
                startedWith = token;
                return "reference";
            }
        };
        runner = new GatedResourceJobRunner(repository, gate, windows, changeControl, approvals, rights, () -> {
            if (keycloakDown) {
                throw new IllegalStateException("no token");
            }
            return serviceAccount;
        }, List.of(handler), java.time.Clock.systemUTC());
        plans = new ResourceJobChangePlans(repository, gate, List.of(handler));
        window(cluster, true);
        window(member, false);
        requesterHas("slm-user", "slm-operator");
        mayChange(cluster, true);
        mayChange(member, true);
    }

    private void requesterHas(String... roles) {
        when(keycloak.getUserAccess("user-1")).thenReturn(Optional.of(new KeycloakUserAccess("user-1", Set.of(roles), Set.of())));
    }

    private void mayChange(UUID id, boolean allowed) {
        when(access.hasAccess(any(), eq(id), any(), eq(AccessMode.WRITE))).thenReturn(allowed);
    }

    @AfterEach
    void cleanUp() {
        repository.findAll().stream().map(GatedResourceJob::getPayloadRef).filter(Objects::nonNull)
                .forEach(new GatedResourceJobPayloads(vault)::delete);
        repository.deleteAll();
    }

    /** Poll interval 0: every tick evaluates. */
    private void window(UUID resourceId, boolean open) {
        var state = new ProductionWindowState(resourceId, profile, open, open ? "open" : "closed", null, null, 60, 0);
        when(windows.stateOf(resourceId)).thenReturn(state);
        when(windows.stateOf(resourceId, profile)).thenReturn(state);
    }

    private GatedResourceJob waiting() {
        return gate.gate(ResourceOperation.of(ResourceJobKind.CLUSTER_SCALE, cluster, member),
                Map.of("resourceId", "r"), user).orElseThrow();
    }

    private GatedResourceJob stored(GatedResourceJob job) {
        return repository.findById(job.getId()).orElseThrow();
    }

    @Test
    void startsNowWithoutWindowOrWithOpenWindows() {
        window(member, true);
        assertThat(gate.gate(ResourceOperation.of(ResourceJobKind.CLUSTER_SCALE, cluster, member), Map.of(), user)).isEmpty();
        when(windows.stateOf(member)).thenReturn(ProductionWindowState.none(member));
        assertThat(gate.gate(ResourceOperation.of(ResourceJobKind.CLUSTER_SCALE, member), Map.of(), user)).isEmpty();
        assertThat(repository.count()).isZero();
    }

    @Test
    void waitsUntilTheWindowsOfAllResourcesAreOpenAtTheSameTime() {
        var job = waiting();
        assertThat(stored(job).getRequestedBy()).isEqualTo("user-1");
        assertThat(Duration.between(Instant.now(), stored(job).getDeadline().toInstant())).isBetween(
                Duration.ofMinutes(59), Duration.ofMinutes(60));

        runner.tick();
        window(cluster, false);
        window(member, true);
        runner.tick();
        assertThat(started).isEmpty();
        assertThat(stored(job).getLastEvaluation()).contains(cluster.toString()).doesNotContain(member.toString());

        window(cluster, true);
        runner.tick();
        runner.tick();
        assertThat(started).containsExactly("{\"resourceId\":\"r\"}");
        assertThat(stored(job).getState()).isEqualTo(GatedResourceJobState.STARTED);
        assertThat(payloadsInVault()).isEmpty();
    }

    private static List<String> payloadsInVault() {
        return vault.kv(GatedResourceJobPayloads.VAULT_ENGINE)
                .listSecretKeysOfPath(GatedResourceJobPayloads.VAULT_FOLDER);
    }

    private static final String SECRET = "invented-Passw0rd";

    private GatedResourceJob waitingWithSecret() {
        return gate.gate(ResourceOperation.of(ResourceJobKind.CLUSTER_SCALE, cluster, member),
                Map.of("password", SECRET), user).orElseThrow();
    }

    private String databaseRows() {
        return jdbc.queryForList("select * from gated_resource_job").toString();
    }

    @Test
    void payloadIsOnlyInVaultAndReachesTheStartedJob() {
        waitingWithSecret();
        var approved = gate.awaitApproval(ResourceOperation.of(ResourceJobKind.CLUSTER_SCALE, UUID.randomUUID()),
                JobSubject.of("worker", "w-1"), Map.of("password", SECRET), user);
        assertThat(databaseRows()).contains(approved.getId().toString()).doesNotContain(SECRET);
        assertThat(payloadsInVault()).hasSize(2);

        gate.cancel(stored(approved), "user-1");
        assertThat(payloadsInVault()).hasSize(1);
        window(member, true);
        runner.tick();
        assertThat(started).containsExactly("{\"password\":\"" + SECRET + "\"}");
        assertThat(databaseRows()).doesNotContain(SECRET);
        assertThat(payloadsInVault()).isEmpty();
    }

    @Test
    void nothingIsStoredWithoutVault() {
        doThrow(new IllegalStateException(SECRET)).when(payloads).write(any(), any());
        assertThatThrownBy(this::waitingWithSecret).hasNoCause().hasMessageNotContaining(SECRET)
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
        assertThat(repository.count()).isZero();
    }

    @Test
    void keepsWaitingWhileVaultIsDown() {
        var job = waiting();
        window(member, true);
        doThrow(new IllegalStateException("down")).when(payloads).read(any());
        runner.tick();
        assertThat(stored(job).getState()).isEqualTo(GatedResourceJobState.WAITING);
        assertThat(stored(job).getLastEvaluation()).contains("Vault");

        doCallRealMethod().when(payloads).read(any());
        runner.tick();
        assertThat(stored(job).getState()).isEqualTo(GatedResourceJobState.STARTED);
    }

    @Test
    void jobWithoutItsPayloadFails() {
        var job = waiting();
        payloads.delete(stored(job).getPayloadRef());
        window(member, true);
        runner.tick();
        assertThat(stored(job).getState()).isEqualTo(GatedResourceJobState.FAILED);
        assertThat(started).isEmpty();
    }

    @Test
    void payloadIsDeletedLaterIfVaultIsDownAtTheEnd() {
        var job = waiting();
        doThrow(new IllegalStateException("down")).when(payloads).delete(any());
        gate.cancel(stored(job), "user-1");
        assertThat(stored(job).getState()).isEqualTo(GatedResourceJobState.CANCELLED);
        assertThat(payloadsInVault()).hasSize(1);

        doCallRealMethod().when(payloads).delete(any());
        runner.tick();
        assertThat(payloadsInVault()).isEmpty();
        assertThat(stored(job).getPayloadRef()).isNull();
        assertThat(stored(job).getState()).isEqualTo(GatedResourceJobState.CANCELLED);
    }

    private GatedResourceJob unapproved() {
        return gate.awaitApproval(ResourceOperation.of(ResourceJobKind.CLUSTER_SCALE, cluster, member),
                new JobSubject("worker", "w-1", null, "2"), Map.of("resourceId", "r"), user);
    }

    @Test
    void planOfAJobDescribesItWithoutItsPayload() {
        var id = unapproved().getId().toString();
        var plan = plans.plan(id).orElseThrow();
        assertThat(plan.title()).isEqualTo("CLUSTER_SCALE: worker");
        assertThat(plan.requesterId()).isEqualTo("user-1");
        assertThat(plan.items()).extracting(ResourceChangePlan.Item::resourceId).containsExactly(cluster, member);
        assertThat(plan.items()).allSatisfy(item -> assertThat(item.toVersion()).isEqualTo("2"));
        // the same request again is another plan with another hash
        assertThat(plan.contentHash()).hasSize(64)
                .isNotEqualTo(plans.plan(unapproved().getId().toString()).orElseThrow().contentHash());
        // unknown, malformed or never meant to be approved
        assertThat(plans.plan(UUID.randomUUID().toString())).isEmpty();
        assertThat(plans.plan("x")).isEmpty();
        assertThat(plans.plan(waiting().getId().toString())).isEmpty();
    }

    @Test
    void planReportsTheResultOfTheStartedJob() {
        window(member, true);
        var id = unapproved().getId().toString();
        plans.start(id, UUID.randomUUID());
        assertThat(plans.status(id).progress()).isEqualTo(ResourceChangePlanStatus.Progress.RUNNING);
        runner.tick();
        assertThat(plans.status(id).progress()).isEqualTo(ResourceChangePlanStatus.Progress.SUCCEEDED);
        // ending a started plan changes nothing
        plans.end(id, UUID.randomUUID(), ResourceChangePlanOutcome.REJECTED, "late");
        assertThat(plans.status(id).progress()).isEqualTo(ResourceChangePlanStatus.Progress.SUCCEEDED);
    }

    @Test
    void endedPlansNeverStart() {
        window(member, true);
        var rejected = unapproved().getId().toString();
        plans.end(rejected, UUID.randomUUID(), ResourceChangePlanOutcome.REJECTED, "rejected");
        assertThat(plans.status(rejected)).isEqualTo(ResourceChangePlanStatus.canceled("rejected"));
        assertThatThrownBy(() -> plans.start(rejected, UUID.randomUUID())).isInstanceOf(ResponseStatusException.class);

        var approved = unapproved().getId().toString();
        var changeRequest = UUID.randomUUID();
        plans.start(approved, changeRequest);
        plans.end(approved, UUID.randomUUID(), ResourceChangePlanOutcome.REJECTED, "of another change request");
        assertThat(plans.status(approved).progress()).isEqualTo(ResourceChangePlanStatus.Progress.RUNNING);
        plans.end(approved, changeRequest, ResourceChangePlanOutcome.REJECTED, "revoked");
        runner.tick();
        assertThat(started).isEmpty();
        assertThat(plans.status(approved).progress()).isEqualTo(ResourceChangePlanStatus.Progress.CANCELED);
    }

    private JobStartDecision decideForPlan(String subjectId) {
        var plan = new ResourceChangePlan("rollout", "7", "Rollout", "user-1", ResourceJobKind.CLUSTER_SCALE,
                List.of(new ResourceChangePlan.Item(cluster, "Worker", "w-1", null, null),
                        new ResourceChangePlan.Item(member, "Worker", "w-1", null, null)), null, "hash");
        return gate.decide(ResourceOperation.of(ResourceJobKind.CLUSTER_SCALE, member), subjectId, plan,
                UUID.randomUUID());
    }

    @Test
    void approvedPlanPassesChangeControlButNotTheWindow() {
        when(changeControl.isUnderChangeControl(any())).thenReturn(true);
        assertThat(decideForPlan("w-1")).isInstanceOf(JobStartDecision.WindowClosed.class);
        window(member, true);
        // the approval is not used up
        assertThat(decideForPlan("w-1")).isEqualTo(new JobStartDecision.StartNow());
        assertThat(decideForPlan("w-1")).isEqualTo(new JobStartDecision.StartNow());
        assertThat(askedFor).isEqualTo("rollout:7");
        window(member, false);
        approval = ResourceChangeApprovals.Approval.EXECUTING_EMERGENCY;
        assertThat(decideForPlan("w-1")).isEqualTo(new JobStartDecision.StartNow());
    }

    @Test
    void planPermitsNothingWithoutApprovalOrForAnotherJob() {
        window(member, true);
        assertThatThrownBy(() -> decideForPlan("w-2")).isInstanceOf(ChangeNotApprovedException.class);
        assertThatThrownBy(() -> decideForPlan(null)).isInstanceOf(ChangeNotApprovedException.class);
        approval = ResourceChangeApprovals.Approval.NONE;
        assertThatThrownBy(() -> decideForPlan("w-1")).isInstanceOf(ChangeNotApprovedException.class);
        approval = null;
        assertThatThrownBy(() -> decideForPlan("w-1")).isInstanceOf(JobCheckUnavailableException.class);
        approval = ResourceChangeApprovals.Approval.EXECUTING_EMERGENCY;
        requesterHas("slm-user");
        assertThatThrownBy(() -> decideForPlan("w-1")).isInstanceOf(RequesterRights.RequesterRightsLostException.class);
    }

    @Test
    void doesNotStartWithoutApprovalEvenIfTheWindowIsOpen() {
        window(member, true);
        var job = unapproved();
        runner.tick();
        assertThat(started).isEmpty();
        assertThat(stored(job).getState()).isEqualTo(GatedResourceJobState.AWAITING_APPROVAL);
        // it blocks no other job of the resource
        assertThat(gate.gate(ResourceOperation.of(ResourceJobKind.CLUSTER_SCALE, member), Map.of(), user)).isEmpty();
    }

    @Test
    void approvedJobWaitsForTheWindowAndStartsUnderChangeControl() {
        when(changeControl.isUnderChangeControl(any())).thenReturn(true);
        var changeRequest = UUID.randomUUID();
        var job = gate.approved(unapproved(), changeRequest);
        gate.approved(stored(job), changeRequest);
        runner.tick();
        assertThat(started).isEmpty();
        assertThat(stored(job).getState()).isEqualTo(GatedResourceJobState.WAITING);
        window(member, true);
        runner.tick();
        assertThat(started).containsExactly("{\"resourceId\":\"r\"}");
        assertThat(askedFor).isEqualTo("resource-job:" + job.getId());
        assertThat(stored(job).getState()).isEqualTo(GatedResourceJobState.STARTED);
    }

    @Test
    void approvedJobStartsOnResourcesWithoutWindow() {
        when(windows.stateOf(cluster)).thenReturn(ProductionWindowState.none(cluster));
        when(windows.stateOf(member)).thenReturn(ProductionWindowState.none(member));
        var job = gate.approved(unapproved(), UUID.randomUUID());
        runner.tick();
        assertThat(stored(job).getState()).isEqualTo(GatedResourceJobState.STARTED);
    }

    @Test
    void emergencySkipsTheWindowButNotTheRightsOfTheRequester() {
        approval = ResourceChangeApprovals.Approval.EXECUTING_EMERGENCY;
        var first = gate.approved(unapproved(), UUID.randomUUID());
        runner.tick();
        assertThat(stored(first).getState()).isEqualTo(GatedResourceJobState.STARTED);
        requesterHas("slm-user");
        var second = gate.approved(unapproved(), UUID.randomUUID());
        runner.tick();
        assertThat(stored(second).getState()).isEqualTo(GatedResourceJobState.FAILED);
        assertThat(started).hasSize(1);
    }

    @Test
    void emergencyReplacesAWaitingJobOfTheSameResource() {
        var waiting = waiting();
        assertThatThrownBy(() -> gate.approved(unapproved(), UUID.randomUUID()))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(stored(waiting).getState()).isEqualTo(GatedResourceJobState.WAITING);

        approval = ResourceChangeApprovals.Approval.EXECUTING_EMERGENCY;
        var changeRequest = UUID.randomUUID();
        var job = gate.approved(unapproved(), changeRequest);
        assertThat(stored(waiting).getState()).isEqualTo(GatedResourceJobState.CANCELLED);
        assertThat(stored(waiting).getFailure()).contains(changeRequest.toString());
        assertThat(stored(waiting).getPayload()).isNull();
        runner.tick();
        assertThat(stored(job).getState()).isEqualTo(GatedResourceJobState.STARTED);
        assertThat(started).hasSize(1);
    }

    @Test
    void nothingIsReplacedIfTheEmergencyIsNotConfirmedOrTheOtherJobIsStarting() {
        var waiting = waiting();
        approval = null;
        assertThatThrownBy(() -> gate.approved(unapproved(), UUID.randomUUID()))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(stored(waiting).getState()).isEqualTo(GatedResourceJobState.WAITING);

        waiting = stored(waiting);
        waiting.setState(GatedResourceJobState.STARTING);
        repository.saveAndFlush(waiting);
        approval = ResourceChangeApprovals.Approval.EXECUTING_EMERGENCY;
        assertThatThrownBy(() -> gate.approved(unapproved(), UUID.randomUUID()))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(stored(waiting).getState()).isEqualTo(GatedResourceJobState.STARTING);
    }

    @Test
    void approvalIsAskedAgainWhileTheJobWaits() {
        var job = gate.approved(unapproved(), UUID.randomUUID());
        window(member, true);
        approval = null;
        runner.tick();
        assertThat(stored(job).getState()).isEqualTo(GatedResourceJobState.WAITING);
        assertThat(stored(job).getLastEvaluation()).contains("could not be checked");
        approval = ResourceChangeApprovals.Approval.NONE;
        runner.tick();
        assertThat(stored(job).getState()).isEqualTo(GatedResourceJobState.FAILED);
        assertThat(started).isEmpty();
    }

    @Test
    void endedJobsCannotBeApproved() {
        var job = unapproved();
        gate.cancel(stored(job), "user-1");
        assertThat(stored(job).getPayloadRef()).isNull();
        assertThatThrownBy(() -> gate.approved(stored(job), UUID.randomUUID()))
                .isInstanceOf(ResponseStatusException.class);
        var forgotten = stored(unapproved());
        forgotten.setDeadline(Date.from(Instant.now().minusSeconds(1)));
        repository.save(forgotten);
        runner.tick();
        assertThat(stored(forgotten).getState()).isEqualTo(GatedResourceJobState.TIMED_OUT);
    }

    private JobStartDecision decide() {
        return gate.decide(ResourceOperation.of(ResourceJobKind.CLUSTER_SCALE, cluster, member), "user-1");
    }

    @Test
    void decidesWithoutStoringAJob() {
        assertThat(decide()).isInstanceOfSatisfying(JobStartDecision.WindowClosed.class,
                closed -> assertThat(closed.detail()).contains(member.toString()).doesNotContain(cluster.toString()));
        window(member, true);
        assertThat(decide()).isEqualTo(new JobStartDecision.StartNow());
        when(windows.stateOf(member)).thenReturn(ProductionWindowState.none(member));
        assertThat(decide()).isEqualTo(new JobStartDecision.StartNow());
        assertThat(repository.count()).isZero();
    }

    @Test
    void decidesThatAWaitingJobGoesFirst() {
        var job = waiting();
        window(member, true);
        assertThat(decide()).isEqualTo(new JobStartDecision.OtherJobWaits(job.getId(), ResourceJobKind.CLUSTER_SCALE));
    }

    @Test
    void decisionNeedsTheCurrentRightsOfTheRequester() {
        window(member, true);
        requesterHas("slm-user");
        assertThatThrownBy(this::decide).isInstanceOf(RequesterRights.RequesterRightsLostException.class);
        requesterHas("slm-operator", "slm-agent");
        assertThatThrownBy(this::decide).isInstanceOf(RequesterRights.RequesterRightsLostException.class);
        requesterHas("slm-operator");
        mayChange(member, false);
        assertThatThrownBy(this::decide).isInstanceOf(RequesterRights.RequesterRightsLostException.class);
        when(keycloak.getUserAccess("user-1")).thenReturn(Optional.empty());
        assertThatThrownBy(this::decide).isInstanceOf(RequesterRights.RequesterRightsLostException.class);
    }

    @Test
    void decisionUnderChangeControlNeedsAChangeRequestAlsoForAdmins() {
        window(member, true);
        when(changeControl.underChangeControl(any())).thenReturn(Set.of(member));
        assertThatThrownBy(this::decide).isInstanceOf(ResourceUnderChangeControlException.class);
        requesterHas("slm-operator", "slm-admin");
        assertThatThrownBy(this::decide).isInstanceOf(ResourceUnderChangeControlException.class);
    }

    @Test
    void failedChecksAreNotTheSameAsRefusals() {
        window(member, true);
        when(windows.stateOf(member)).thenThrow(new IllegalStateException("secret"));
        assertThatThrownBy(this::decide).isInstanceOf(JobCheckUnavailableException.class).hasNoCause()
                .hasMessageNotContaining("secret");
        when(changeControl.underChangeControl(any())).thenThrow(new IllegalStateException("down"));
        assertThatThrownBy(this::decide).isInstanceOf(JobCheckUnavailableException.class);
        when(keycloak.getUserAccess("user-1")).thenThrow(new IllegalStateException("down"));
        assertThatThrownBy(this::decide).isInstanceOf(JobCheckUnavailableException.class);
    }

    @Test
    void decisionNeedsResources() {
        assertThatThrownBy(() -> gate.decide(ResourceOperation.of(ResourceJobKind.CLUSTER_SCALE), "user-1"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void oneWaitingJobPerResource() {
        waiting();
        assertThatThrownBy(() -> gate.gate(ResourceOperation.of(ResourceJobKind.CAPABILITY_INSTALL, member), Map.of(), user))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
    }

    @Test
    void timesOutAndIsNotStartedAfterwards() {
        var job = waiting();
        job.setDeadline(Date.from(Instant.now().minusSeconds(1)));
        repository.saveAndFlush(job);
        window(member, true);
        runner.tick();
        assertThat(stored(job).getState()).isEqualTo(GatedResourceJobState.TIMED_OUT);
        assertThat(started).isEmpty();
    }

    @Test
    void failsWhenTheResourceCameUnderChangeControl() {
        var job = waiting();
        window(member, true);
        when(changeControl.isUnderChangeControl(any())).thenThrow(new IllegalStateException("down"));
        runner.tick();
        assertThat(stored(job).getState()).isEqualTo(GatedResourceJobState.WAITING);

        org.mockito.Mockito.doReturn(false).when(changeControl).isUnderChangeControl(cluster);
        org.mockito.Mockito.doReturn(true).when(changeControl).isUnderChangeControl(eq(member));
        runner.tick();
        assertThat(stored(job).getState()).isEqualTo(GatedResourceJobState.FAILED);
        assertThat(started).isEmpty();
    }

    @Test
    void failsWhenTheProfileWasDeletedOrTheStartFails() {
        var job = waiting();
        when(windows.stateOf(member, profile)).thenThrow(new ResponseStatusException(HttpStatus.GONE, "deleted"));
        runner.tick();
        assertThat(stored(job).getFailure()).isEqualTo("deleted");

        org.mockito.Mockito.reset(windows);
        window(cluster, true);
        window(member, false);
        var second = waiting();
        window(member, true);
        startFailure = new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "no credentials");
        runner.tick();
        assertThat(stored(second).getState()).isEqualTo(GatedResourceJobState.FAILED);
        assertThat(stored(second).getFailure()).contains("no credentials");
    }

    @Test
    void interruptedStartFailsAndCancelledJobDoesNotStart() {
        var job = waiting();
        job.setState(GatedResourceJobState.STARTING);
        repository.saveAndFlush(job);
        runner.failInterruptedStarts();
        assertThat(stored(job).getState()).isEqualTo(GatedResourceJobState.FAILED);

        var second = waiting();
        var staleCopy = stored(second);
        gate.cancel(stored(second), "user-1");
        window(member, true);
        runner.process(staleCopy);
        assertThat(stored(second).getState()).isEqualTo(GatedResourceJobState.CANCELLED);
        assertThat(started).isEmpty();
        assertThatThrownBy(() -> gate.cancel(stored(second), "user-1")).isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void startsWithTheServiceAccountForTheRequesterAndNotifiesThem() {
        waiting();
        window(member, true);
        runner.tick();

        assertThat(DelayedJobToken.userIdOf(startedWith)).isEqualTo("user-1");
        assertThat(DelayedJobToken.onBehalfOf(startedWith)).isEqualTo("user-1");
        assertThat(startedWith.getToken().getTokenValue()).isEqualTo("sa");
        org.mockito.Mockito.verify(notifications).sendMessage(any());
    }

    @Test
    void keepsWaitingWhileKeycloakIsDown() {
        var job = waiting();
        window(member, true);
        keycloakDown = true;
        runner.tick();
        assertThat(stored(job).getState()).isEqualTo(GatedResourceJobState.WAITING);
        assertThat(stored(job).getLastEvaluation()).contains("Keycloak");

        keycloakDown = false;
        runner.tick();
        assertThat(stored(job).getState()).isEqualTo(GatedResourceJobState.STARTED);
    }

    @Test
    void failsWhenTheRequesterLostTheRoleOrAccessOrWasDeleted() {
        window(member, true);
        requesterHas("slm-user");
        assertThat(failureOfWaitingJob()).contains("slm-operator");

        requesterHas("slm-operator", "slm-agent");
        assertThat(failureOfWaitingJob()).contains("agent");

        when(keycloak.getUserAccess("user-1")).thenReturn(Optional.empty());
        assertThat(failureOfWaitingJob()).contains("deleted or disabled");
        assertThat(started).isEmpty();
    }

    private String failureOfWaitingJob() {
        window(member, false);
        var job = waiting();
        window(member, true);
        runner.tick();
        assertThat(stored(job).getState()).isEqualTo(GatedResourceJobState.FAILED);
        return stored(job).getFailure();
    }

    @Test
    void failsOnlyWhenAccessWasLostThatTheRequesterHad() {
        // only the access to the cluster was needed to request the job, the member belongs to somebody else
        mayChange(member, false);
        var job = waiting();
        assertThat(stored(job).getAccessChecked()).containsExactly(cluster);
        window(member, true);
        runner.tick();
        assertThat(stored(job).getState()).isEqualTo(GatedResourceJobState.STARTED);

        window(member, false);
        var second = waiting();
        mayChange(cluster, false);
        window(member, true);
        runner.tick();
        assertThat(stored(second).getState()).isEqualTo(GatedResourceJobState.FAILED);
        assertThat(stored(second).getFailure()).contains("access");
    }

    @Test
    void keepsWaitingWhileTheRightsAreUnknown() {
        var job = waiting();
        window(member, true);
        when(keycloak.getUserAccess("user-1")).thenThrow(new IllegalStateException("connection refused"));
        runner.tick();
        assertThat(stored(job).getState()).isEqualTo(GatedResourceJobState.WAITING);
        assertThat(stored(job).getLastEvaluation()).contains("rights of the requester");
    }

    @Test
    void jobWithoutChangeRequestFailsIfTheResourceCameUnderChangeControl() {
        org.mockito.Mockito.doReturn(true).when(changeControl).isUnderChangeControl(any());
        requesterHas("slm-operator", "slm-admin");
        var job = waiting();
        window(member, true);
        runner.tick();
        assertThat(started).isEmpty();
        assertThat(stored(job).getState()).isEqualTo(GatedResourceJobState.FAILED);
        assertThat(stored(job).getFailure()).contains("change control");
    }

    @Test
    void approvedJobOfAnAgentStartsButNotOfADevice() {
        window(member, true);
        requesterHas("slm-user", "slm-agent");
        var job = unapproved();
        gate.approved(job, UUID.randomUUID());
        runner.tick();
        assertThat(stored(job).getState()).isEqualTo(GatedResourceJobState.STARTED);

        var ofDevice = unapproved();
        gate.approved(ofDevice, UUID.randomUUID());
        requesterHas("slm-user", "slm-agent", "slm-device");
        runner.tick();
        assertThat(stored(ofDevice).getState()).isEqualTo(GatedResourceJobState.FAILED);
    }

    private Optional<GatedResourceJob> waitingWith(boolean needsApproval) {
        return gate.gate(ResourceOperation.of(ResourceJobKind.CLUSTER_SCALE, cluster, member), needsApproval,
                () -> JobSubject.of("worker", "w-1"), Map.of(), user);
    }

    @Test
    void jobThatNeedsApprovalIsStoredEvenIfTheWindowIsOpen() {
        window(member, true);
        assertThat(waitingWith(true).orElseThrow().getState()).isEqualTo(GatedResourceJobState.AWAITING_APPROVAL);
        assertThat(waitingWith(false)).isEmpty();
    }

    @Test
    void onlyACancelBySomeoneElseIsNotified() {
        gate.cancel(waiting(), "user-1");
        org.mockito.Mockito.verifyNoInteractions(notifications);
        gate.cancel(waiting(), "admin-1");
        org.mockito.Mockito.verify(notifications).sendMessage(any());
    }

    @Test
    void failedNotificationDoesNotChangeTheJob() {
        var job = waiting();
        window(member, true);
        org.mockito.Mockito.doThrow(new IllegalStateException("broker down")).when(notifications).sendMessage(any());
        runner.tick();
        assertThat(stored(job).getState()).isEqualTo(GatedResourceJobState.STARTED);
    }
}
