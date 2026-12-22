package org.eclipse.slm.service_management.features.service_deployment.impl.verification;

import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionValue;
import org.eclipse.slm.service_management.features.service_deployment.api.checks.CheckResult;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrder;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrderResult;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrderType;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.VerificationState;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstance;
import org.eclipse.slm.service_management.features.service_deployment.impl.checks.ServiceCheckRunner;
import org.eclipse.slm.service_management.features.service_deployment.impl.deployment.ServiceOrderJpaRepository;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancePersistence;
import org.eclipse.slm.service_management.features.service_deployment.impl.update.ServiceUpdateHandler;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceOffering;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.docker.container.DockerContainerDeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.PostDeploymentCheckRule;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersion;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferings.ServiceOfferingHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.*;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.eclipse.slm.service_management.features.service_deployment.impl.ServiceJobTestData.jwt;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class PostDeploymentVerifierTest {

    private ServiceOrderJpaRepository orders;
    private ServiceInstancePersistence persistence;
    private ServiceCheckRunner runner;
    private ServiceUpdateHandler updateHandler;
    private org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceOffering offeringOf(ServiceInstance i) {
        return offering;
    }

    private org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceOffering offering;
    private PostDeploymentVerifier verifier;
    private ServiceInstance instance;
    private ServiceOfferingVersion v1, v2;
    private ServiceOrder updateOrder;
    private PostDeploymentCheckRule rule;
    private org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstanceEventMessageSender eventSender;
    private final Date now = new Date(1_800_000_000_000L);

    @BeforeEach
    void setUp() throws Exception {
        orders = mock(ServiceOrderJpaRepository.class);
        persistence = mock(ServiceInstancePersistence.class);
        runner = mock(ServiceCheckRunner.class);
        updateHandler = mock(ServiceUpdateHandler.class);
        eventSender = mock(org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstanceEventMessageSender.class);
        var offeringHandler = mock(ServiceOfferingHandler.class);
        offering = new ServiceOffering(UUID.randomUUID());
        v1 = new ServiceOfferingVersion(UUID.randomUUID(), offering, "1.0.0", new DockerContainerDeploymentDefinition());
        v2 = new ServiceOfferingVersion(UUID.randomUUID(), offering, "2.0.0", new DockerContainerDeploymentDefinition());
        rule = new PostDeploymentCheckRule(Map.of("limit", 3), 10, 30);
        v2.setPostDeploymentCheck(rule);
        offering.getVersions().add(v1);
        offering.getVersions().add(v2);
        when(offeringHandler.getServiceOfferingById(offering.getId())).thenReturn(offering);
        instance = new ServiceInstance(UUID.randomUUID(), new ArrayList<>(), new HashMap<>(), UUID.randomUUID(),
                UUID.randomUUID(), offering.getId(), v2.getId(), new ArrayList<>(), new ArrayList<>());
        when(persistence.getByIdUnfiltered(instance.getId())).thenReturn(Optional.of(instance));

        var deploy = order(v1, ServiceOrderType.DEPLOY, 1);
        updateOrder = order(v2, ServiceOrderType.UPDATE, 2);
        updateOrder.setVerificationState(VerificationState.PENDING);
        updateOrder.setVerificationDeadline(new Date(now.getTime() + 600_000));
        when(orders.findByServiceInstanceId(instance.getId())).thenReturn(List.of(deploy, updateOrder));
        when(orders.findById(updateOrder.getId())).thenReturn(Optional.of(updateOrder));
        when(updateHandler.updateServiceInstance(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new org.eclipse.slm.service_management.features.service_deployment.api.update.UpdateJobRun(
                        "u", instance.getId(), new ServiceOrder(), instance.getResourceId(), v1));

        verifier = new PostDeploymentVerifier(orders, persistence, offeringHandler, runner, updateHandler,
                () -> jwt(), eventSender, mock(org.eclipse.slm.service_management.features.service_deployment.impl.gates.JobGateService.class),
                Clock.fixed(Instant.ofEpochMilli(now.getTime()), ZoneOffset.UTC));
    }

    private ServiceOrder order(ServiceOfferingVersion v, ServiceOrderType t, int day) {
        var o = new ServiceOrder(UUID.randomUUID());
        o.setServiceInstanceId(instance.getId());
        o.setServiceOfferingVersionId(v.getId());
        o.setContentHash(v.getContentHash());
        o.setType(t);
        o.setServiceOrderResult(ServiceOrderResult.SUCCESSFULL);
        o.setCreated(new Date(day * 86_400_000L));
        return o;
    }

    @Test
    void runsCheckWithRuleParametersAndRemembersTime() throws Exception {
        when(runner.runOnce(any(), eq(instance), any(), any())).thenReturn(new CompletableFuture<>());

        verifier.process(updateOrder);

        verify(runner).runOnce(any(), eq(instance), argThat(spec -> spec.getParameters().equals(Map.of("limit", 3))), any());
        assertThat(updateOrder.getLastCheckAt()).isEqualTo(now);
    }

    @Test
    void doesNotCheckBeforeIntervalElapsed() throws Exception {
        updateOrder.setLastCheckAt(new Date(now.getTime() - 5_000));

        verifier.process(updateOrder);

        verifyNoInteractions(runner);
    }

    @Test
    void failedCheckRollsBackToPreviousVersionAndMarksOrderFailed() throws Exception {
        updateOrder.setVerificationLastResult("PASSED");

        verifier.onCheckResult(updateOrder.getId(), CheckResult.FAILED, rule);

        assertThat(updateOrder.getVerificationState()).isEqualTo(VerificationState.FAILED);
        assertThat(updateOrder.getVerificationLastResult()).isEqualTo("FAILED");
        verify(updateHandler).updateServiceInstance(any(), eq(instance), eq(v1), eq(ServiceOrderType.ROLLBACK),
                argThat(r -> r.contains("FAILED")), eq(updateOrder.getTriggeredBy()), isNull());
    }

    @Test
    void failedCheckAfterAChangeOfOptionsGoesBackToThePreviousValuesNotToThePreviousVersion() throws Exception {
        var deploy = order(v1, ServiceOrderType.DEPLOY, 0);
        var before = order(v2, ServiceOrderType.UPDATE, 1);
        before.setServiceOptionValues(List.of(new ServiceOptionValue("app|LIMIT", 5)));
        updateOrder.setServiceOptionValues(List.of(new ServiceOptionValue("app|LIMIT", 9)));
        when(orders.findByServiceInstanceId(instance.getId())).thenReturn(List.of(deploy, before, updateOrder));

        verifier.onCheckResult(updateOrder.getId(), CheckResult.FAILED, rule);

        verify(updateHandler).updateServiceInstance(any(), eq(instance), eq(v2), eq(ServiceOrderType.ROLLBACK), any(),
                any(), any());
    }

    @Test
    void failedCheckAfterARepeatedUpdateWithTheSameOptionsStillGoesToThePreviousVersion() throws Exception {
        when(orders.findByServiceInstanceId(instance.getId())).thenReturn(List.of(order(v1, ServiceOrderType.DEPLOY, 0),
                order(v2, ServiceOrderType.UPDATE, 1), updateOrder));

        verifier.onCheckResult(updateOrder.getId(), CheckResult.FAILED, rule);

        verify(updateHandler).updateServiceInstance(any(), eq(instance), eq(v1), eq(ServiceOrderType.ROLLBACK), any(),
                any(), any());
    }

    @Test
    void rollbackKeepsOnBehalfOfOfTheUpdateOrder() throws Exception {
        updateOrder.setOnBehalfOf("approver");
        updateOrder.setChangeRequestId(UUID.randomUUID());

        verifier.onCheckResult(updateOrder.getId(), CheckResult.FAILED, rule);

        verify(updateHandler).updateServiceInstance(any(), eq(instance), eq(v1), eq(ServiceOrderType.ROLLBACK), any(),
                eq("approver"), eq(updateOrder.getChangeRequestId()));
    }

    @SuppressWarnings("unchecked")
    private static <T> org.springframework.beans.factory.ObjectProvider<T> providerOf(T bean) {
        var provider = mock(org.springframework.beans.factory.ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(bean);
        return provider;
    }

    private org.eclipse.slm.service_management.features.change_requests.api.ChangeRequest recorded(UUID id) {
        var cr = mock(org.eclipse.slm.service_management.features.change_requests.api.ChangeRequest.class);
        when(cr.id()).thenReturn(id);
        return cr;
    }

    @Test
    void automaticRollbackIsRecordedAsSystemChangeRequestAndCarriesItsId() throws Exception {
        var recorder = mock(org.eclipse.slm.service_management.features.change_requests.api.spi.SystemChangeRequests.class);
        var recordedId = UUID.randomUUID();
        var recordedCr = recorded(recordedId);
        when(recorder.recordStarted(any())).thenReturn(recordedCr);
        verifier.setChangeRequests(providerOf(recorder), providerOf(null));
        updateOrder.setOnBehalfOf("approver");
        var updateChangeRequestId = UUID.randomUUID();
        updateOrder.setChangeRequestId(updateChangeRequestId);

        verifier.onCheckResult(updateOrder.getId(), CheckResult.FAILED, rule);

        var captor = org.mockito.ArgumentCaptor.forClass(
                org.eclipse.slm.service_management.features.change_requests.api.spi.SystemChangeRequests.SystemChange.class);
        verify(recorder).recordStarted(captor.capture());
        var change = captor.getValue();
        assertThat(change.action()).isEqualTo(
                org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestAction.ROLLBACK);
        assertThat(change.onBehalfOf()).isEqualTo("approver");
        assertThat(change.relatedChangeRequestId()).isEqualTo(updateChangeRequestId);
        assertThat(change.trigger().type()).isEqualTo("POST_DEPLOYMENT_CHECK");
        assertThat(change.trigger().ref()).isEqualTo(updateOrder.getId().toString());
        assertThat(change.toVersionId()).isEqualTo(v1.getId());
        verify(updateHandler).updateServiceInstance(any(), eq(instance), eq(v1), eq(ServiceOrderType.ROLLBACK), any(),
                eq("approver"), eq(recordedId));
    }

    @Test
    void rollbackStillRunsIfTheChangeRequestCannotBeRecorded() throws Exception {
        var recorder = mock(org.eclipse.slm.service_management.features.change_requests.api.spi.SystemChangeRequests.class);
        when(recorder.recordStarted(any())).thenThrow(new IllegalStateException("db down"));
        verifier.setChangeRequests(providerOf(recorder), providerOf(null));
        var updateChangeRequestId = UUID.randomUUID();
        updateOrder.setChangeRequestId(updateChangeRequestId);

        verifier.onCheckResult(updateOrder.getId(), CheckResult.FAILED, rule);

        verify(updateHandler).updateServiceInstance(any(), eq(instance), eq(v1), eq(ServiceOrderType.ROLLBACK), any(),
                any(), eq(updateChangeRequestId));
    }

    @Test
    void recordedChangeRequestFailsIfTheRollbackCannotBeStarted() throws Exception {
        var recorder = mock(org.eclipse.slm.service_management.features.change_requests.api.spi.SystemChangeRequests.class);
        var completion = mock(org.eclipse.slm.service_management.features.change_requests.api.spi.ChangeRequestCompletion.class);
        var recordedId = UUID.randomUUID();
        var recordedCr = recorded(recordedId);
        when(recorder.recordStarted(any())).thenReturn(recordedCr);
        verifier.setChangeRequests(providerOf(recorder), providerOf(completion));
        when(updateHandler.updateServiceInstance(any(), any(), any(), any(), any(), any(), any()))
                .thenThrow(new IllegalStateException("no job"));

        verifier.onCheckResult(updateOrder.getId(), CheckResult.FAILED, rule);

        verify(completion).complete(eq(recordedId), eq(false), argThat(d -> d.contains("could not be started")));
    }

    @Test
    void failingTokenRequestDoesNotBlockTheOrder() throws Exception {
        var offeringHandler = mock(ServiceOfferingHandler.class);
        when(offeringHandler.getServiceOfferingById(instance.getServiceOfferingId())).thenReturn(offeringOf(instance));
        var verifierWithOffering = new PostDeploymentVerifier(orders, persistence, offeringHandler, runner,
                updateHandler, () -> { throw new IllegalStateException("no token"); }, eventSender,
                mock(org.eclipse.slm.service_management.features.service_deployment.impl.gates.JobGateService.class),
                Clock.fixed(Instant.ofEpochMilli(now.getTime()), ZoneOffset.UTC));

        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                () -> verifierWithOffering.process(updateOrder));
        // not marked in flight: the next tick may try again (a second call reaches the token supplier again)
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                () -> verifierWithOffering.process(updateOrder));
    }

    @Test
    void lastCheckErrorAfterPassedCheckEndsNotVerified() throws Exception {
        verifier.onCheckResult(updateOrder.getId(), CheckResult.PASSED, rule);
        verifier.onCheckResult(updateOrder.getId(), CheckResult.ERROR, rule);
        updateOrder.setVerificationDeadline(new Date(now.getTime() - 1));

        verifier.process(updateOrder);

        assertThat(updateOrder.getVerificationState()).isEqualTo(VerificationState.INCONCLUSIVE);
        assertThat(updateOrder.getReason()).contains("last post-deployment check could not run");
        verifyNoInteractions(updateHandler);
    }

    @Test
    void passedAgainAfterErrorEndsVerified() throws Exception {
        verifier.onCheckResult(updateOrder.getId(), CheckResult.ERROR, rule);
        verifier.onCheckResult(updateOrder.getId(), CheckResult.PASSED, rule);
        updateOrder.setVerificationDeadline(new Date(now.getTime() - 1));

        verifier.process(updateOrder);

        assertThat(updateOrder.getVerificationState()).isEqualTo(VerificationState.PASSED);
    }

    @Test
    void noAutomaticRollbackIfThePreviousVersionChanged() throws Exception {
        v1.setVersion("1.0.1");

        verifier.onCheckResult(updateOrder.getId(), CheckResult.FAILED, rule);

        verify(updateHandler, never()).updateServiceInstance(any(), any(), any(), any(), any(), any(), any());
        assertThat(updateOrder.getReason()).contains("has changed since the instance ran on it");
        verify(eventSender).sendMessage(eq(instance),
                eq(org.eclipse.slm.service_management.features.service_deployment.api.events.ServiceInstanceEventType.CHECK_NEEDS_ATTENTION),
                any());
    }

    @Test
    void errorNeverRollsBack() throws Exception {
        verifier.onCheckResult(updateOrder.getId(), CheckResult.ERROR, rule);
        verifier.onCheckResult(updateOrder.getId(), CheckResult.ERROR, rule);

        verifyNoInteractions(updateHandler);
        assertThat(updateOrder.getVerificationState()).isEqualTo(VerificationState.PENDING);
    }

    @Test
    void windowWithoutAnyPassedCheckIsInconclusive() throws Exception {
        updateOrder.setVerificationDeadline(new Date(now.getTime() - 1));

        verifier.process(updateOrder);

        assertThat(updateOrder.getVerificationState()).isEqualTo(VerificationState.INCONCLUSIVE);
        assertThat(updateOrder.getReason()).contains("Not verified");
        verify(eventSender).sendMessage(eq(instance),
                eq(org.eclipse.slm.service_management.features.service_deployment.api.events.ServiceInstanceEventType.CHECK_NEEDS_ATTENTION),
                any());
        verifyNoInteractions(updateHandler);
    }

    @Test
    void failedRollbackStartIsRecordedOnTheOrder() throws Exception {
        when(updateHandler.updateServiceInstance(any(), any(), any(), any(), any(), any(), any()))
                .thenThrow(new org.springframework.web.server.ResponseStatusException(
                        org.springframework.http.HttpStatus.CONFLICT));

        verifier.onCheckResult(updateOrder.getId(), CheckResult.FAILED, rule);

        assertThat(updateOrder.getVerificationState()).isEqualTo(VerificationState.FAILED);
        assertThat(updateOrder.getReason()).contains("could not be started");
        verify(eventSender).sendMessage(eq(instance),
                eq(org.eclipse.slm.service_management.features.service_deployment.api.events.ServiceInstanceEventType.CHECK_NEEDS_ATTENTION),
                any());
    }

    @Test
    void theOutcomeOfTheWindowIsWrittenToTheChangeLog() throws Exception {
        var changeLog = mock(org.eclipse.slm.service_management.features.service_deployment.impl.provenance.ChangeLogServiceImpl.class);
        verifier.setChangeLogService(changeLog);
        verifier.onCheckResult(updateOrder.getId(), CheckResult.PASSED, rule);
        updateOrder.setVerificationDeadline(new Date(now.getTime() - 1));

        verifier.process(updateOrder);

        var entry = org.mockito.ArgumentCaptor.forClass(
                org.eclipse.slm.service_management.features.service_deployment.api.provenance.ChangeLogEntry.class);
        verify(changeLog).appendBySlm(eq(instance.getId()), entry.capture());
        assertThat(entry.getValue().getAction()).isEqualTo("VERIFICATION");
        assertThat(entry.getValue().getToVersion()).isEqualTo("2.0.0");
        assertThat(entry.getValue().getOrderId()).isEqualTo(updateOrder.getId());
        assertThat(entry.getValue().getEvidenceRefs()).extracting("status").containsExactly("PASSED");
        assertThat(entry.getValue().getDetails()).containsEntry("result", "PASSED").containsEntry("passedChecks", "1");
    }

    @Test
    void aFailedCheckIsWrittenToTheChangeLogAndAFailingChangeLogChangesNothing() throws Exception {
        var changeLog = mock(org.eclipse.slm.service_management.features.service_deployment.impl.provenance.ChangeLogServiceImpl.class);
        when(changeLog.appendBySlm(any(), any())).thenThrow(new IllegalStateException("db down"));
        verifier.setChangeLogService(changeLog);

        verifier.onCheckResult(updateOrder.getId(), CheckResult.FAILED, rule);

        assertThat(updateOrder.getVerificationState()).isEqualTo(VerificationState.FAILED);
        verify(changeLog).appendBySlm(eq(instance.getId()), argThat(e -> e.getDetails().get("result").equals("FAILED")));
        verify(updateHandler).updateServiceInstance(any(), eq(instance), eq(v1), eq(ServiceOrderType.ROLLBACK),
                any(), any(), any());
    }

    @Test
    void passedChecksAreCountedAndWindowPasses() throws Exception {
        verifier.onCheckResult(updateOrder.getId(), CheckResult.PASSED, rule);
        updateOrder.setVerificationDeadline(new Date(now.getTime() - 1));

        verifier.process(updateOrder);

        assertThat(updateOrder.getVerificationState()).isEqualTo(VerificationState.PASSED);
        verifyNoInteractions(runner);
    }

    @Test
    void passesAfterWindowWithoutFurtherCheck() throws Exception {
        updateOrder.setVerificationPassedChecks(2);
        updateOrder.setVerificationDeadline(new Date(now.getTime() - 1));

        verifier.process(updateOrder);

        assertThat(updateOrder.getVerificationState()).isEqualTo(VerificationState.PASSED);
        verifyNoInteractions(runner);
    }

    @Test
    void abortsIfInstanceWasChangedMeanwhile() throws Exception {
        instance.setServiceOfferingVersionId(v1.getId());

        verifier.process(updateOrder);

        assertThat(updateOrder.getVerificationState()).isEqualTo(VerificationState.ABORTED);
        verifyNoInteractions(runner);
    }

    @Test
    void lateResultAfterVerificationEndedIsIgnored() throws Exception {
        updateOrder.setVerificationState(VerificationState.PASSED);

        verifier.onCheckResult(updateOrder.getId(), CheckResult.FAILED, rule);

        verifyNoInteractions(updateHandler);
    }

    @Test
    void lateResultForVersionTheInstanceLeftMeanwhileDoesNotRollBackTheNewVersion() throws Exception {
        instance.setServiceOfferingVersionId(UUID.randomUUID()); // user updated to v3 while the check ran

        verifier.onCheckResult(updateOrder.getId(), CheckResult.FAILED, rule);

        assertThat(updateOrder.getVerificationState()).isEqualTo(VerificationState.ABORTED);
        verifyNoInteractions(updateHandler);
    }
}
