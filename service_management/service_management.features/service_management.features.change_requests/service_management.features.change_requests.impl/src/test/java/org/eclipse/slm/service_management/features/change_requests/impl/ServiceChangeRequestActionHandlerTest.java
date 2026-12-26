package org.eclipse.slm.service_management.features.change_requests.impl;

import org.eclipse.slm.service_management.features.service_deployment.api.deployment.VerificationState;
import org.eclipse.slm.service_management.features.change_requests.api.EvidenceStatus;
import org.springframework.web.server.ResponseStatusException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersion;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionValueType;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionValue;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionType;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionCategory;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOption;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ResolvedTarget;
import org.eclipse.slm.service_management.features.change_requests.api.ServiceOptionValueInput;
import org.eclipse.slm.service_management.features.change_requests.api.RecordedBy;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestCreateRequest;
import org.eclipse.slm.service_management.features.change_requests.api.Change;
import java.util.List;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequest;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestAction;
import org.eclipse.slm.service_management.features.service_deployment.impl.deployment.ServiceOfferingOrderHandler;
import org.eclipse.slm.service_management.features.service_deployment.impl.jobs.ServiceJobRegistry;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancesHandler;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions.ServiceOfferingVersionHandler;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstance;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.Optional;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThat;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ServiceChangeRequestActionHandlerTest {

    private final ServiceInstancesHandler instances = mock(ServiceInstancesHandler.class);
    private final ServiceJobRegistry jobs = mock(ServiceJobRegistry.class);
    private final ServiceOfferingOrderHandler orders = mock(ServiceOfferingOrderHandler.class);
    private final ResourceAccess resourceAccess = mock(ResourceAccess.class);
    @SuppressWarnings("unchecked")
    private final ServiceChangeRequestActionHandler handler = new ServiceChangeRequestActionHandler(
            orders, instances, mock(ServiceOfferingVersionHandler.class), jobs,
            mock(ObjectProvider.class), resourceAccess);
    private final JwtAuthenticationToken system = mock(JwtAuthenticationToken.class);

    private ChangeRequest changeRequest(ChangeRequestAction action) {
        var cr = mock(ChangeRequest.class);
        when(cr.id()).thenReturn(UUID.randomUUID());
        when(cr.action()).thenReturn(action);
        when(cr.title()).thenReturn("title");
        when(cr.targetServiceInstanceId()).thenReturn(UUID.randomUUID());
        when(cr.toVersionId()).thenReturn(UUID.randomUUID());
        when(cr.executedOnBehalfOf()).thenReturn("alice");
        return cr;
    }

    @SuppressWarnings("unchecked")
    private ServiceChangeRequestActionHandler handlerWithContents(java.util.Map<UUID, String> contents) {
        ObjectProvider<org.eclipse.slm.service_management.features.change_requests.api.spi.VersionContentHash> provider =
                mock(ObjectProvider.class);
        var hashes = new org.eclipse.slm.service_management.features.change_requests.api.spi.VersionContentHash() {
            @Override
            public Optional<String> hashOf(UUID offering, UUID version) {
                return Optional.ofNullable(contents.get(version));
            }

            @Override
            public Optional<String> contentOf(UUID offering, UUID version, UUID base) {
                return Optional.ofNullable(contents.get(version));
            }
        };
        when(provider.stream()).thenAnswer(inv -> java.util.stream.Stream.of(hashes));
        return new ServiceChangeRequestActionHandler(orders, instances, mock(ServiceOfferingVersionHandler.class), jobs,
                provider, resourceAccess);
    }

    @Test
    void diffShowsTheContentOfCurrentAgainstTargetVersion() {
        var from = UUID.randomUUID();
        var to = UUID.randomUUID();
        var cr = changeRequest(ChangeRequestAction.UPDATE);
        when(cr.serviceOfferingId()).thenReturn(UUID.randomUUID());
        when(cr.fromVersionId()).thenReturn(from);
        when(cr.toVersionId()).thenReturn(to);
        var h = handlerWithContents(java.util.Map.of(from, "{\n  \"image\" : \"app:1\"\n}",
                to, "{\n  \"image\" : \"app:2\"\n}"));
        assertThat(h.diff(cr)).isEqualTo("--- version " + from + "\n+++ version " + to + "\n@@ -1,3 +1,3 @@\n {\n"
                + "-  \"image\" : \"app:1\"\n+  \"image\" : \"app:2\"\n }\n");
    }

    @Test
    void diffOfANewInstanceAddsTheWholeVersion() {
        var to = UUID.randomUUID();
        var cr = changeRequest(ChangeRequestAction.DEPLOY);
        when(cr.serviceOfferingId()).thenReturn(UUID.randomUUID());
        when(cr.toVersionId()).thenReturn(to);
        assertThat(handlerWithContents(java.util.Map.of(to, "a\nb")).diff(cr))
                .startsWith("--- /dev/null\n+++ version " + to + "\n").contains("+a\n+b\n");
    }

    @Test
    void noDiffWithoutTargetVersionOrUnknownContent() {
        var cr = changeRequest(ChangeRequestAction.UNDEPLOY);
        when(cr.toVersionId()).thenReturn(null);
        assertThat(handlerWithContents(java.util.Map.of()).diff(cr)).isNull();

        var update = changeRequest(ChangeRequestAction.UPDATE);
        when(update.serviceOfferingId()).thenReturn(UUID.randomUUID());
        when(update.fromVersionId()).thenReturn(UUID.randomUUID());
        assertThat(handlerWithContents(java.util.Map.of(update.toVersionId(), "x")).diff(update)).isNull();
    }

    @Test
    void rollbackRunsAsRollbackOrderOnBehalfOfTheApprover() throws Exception {
        when(jobs.find(any())).thenReturn(Optional.empty());
        var cr = changeRequest(ChangeRequestAction.ROLLBACK);
        handler.execute(cr, system);
        var instance = cr.targetServiceInstanceId();
        var version = cr.toVersionId();
        var id = cr.id();
        verify(instances).rollbackServiceInstance(instance, version, "title", "alice", id, system);
        verify(instances, never()).updateServiceInstanceToVersion(any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void updateRunsAsUpdateOrderWithTheChangeRequestId() throws Exception {
        when(jobs.find(any())).thenReturn(Optional.empty());
        var cr = changeRequest(ChangeRequestAction.UPDATE);
        handler.execute(cr, system);
        var instance = cr.targetServiceInstanceId();
        var version = cr.toVersionId();
        var id = cr.id();
        verify(instances).updateServiceInstanceToVersion(instance, version, List.of(), "title", "alice", id, system);
    }

    private ChangeRequest optionUpdate(String oldValue) {
        var cr = changeRequest(ChangeRequestAction.UPDATE);
        when(cr.serviceOptionValues()).thenReturn(List.of(new ServiceOptionValueInput("app|LIMIT", 7),
                new ServiceOptionValueInput("app|PASSWORD", "new")));
        when(cr.changes()).thenReturn(List.of(new Change("option.app|LIMIT", oldValue, "7", RecordedBy.SLM),
                new Change("option.app|PASSWORD", ChangeRequestMapper.MASK, ChangeRequestMapper.MASK, RecordedBy.SLM),
                new Change("option.app|OTHER", "declared", "x", RecordedBy.REQUESTER)));
        var instance = cr.targetServiceInstanceId();
        when(instances.getInstalledOptionValues(instance)).thenReturn(java.util.Map.of("app|LIMIT", 5, "app|PASSWORD", "old"));
        return cr;
    }

    @Test
    void updateAppliesTheOptionValues() throws Exception {
        when(jobs.find(any())).thenReturn(Optional.empty());
        var cr = optionUpdate("5");
        handler.execute(cr, system);
        var instance = cr.targetServiceInstanceId();
        var version = cr.toVersionId();
        var id = cr.id();
        verify(instances).updateServiceInstanceToVersion(instance, version, List.of(new ServiceOptionValue("app|LIMIT", 7),
                new ServiceOptionValue("app|PASSWORD", "new")), "title", "alice", id, system);
    }

    @Test
    void updateFailsIfAnOptionWasChangedAfterTheDecision() throws Exception {
        var cr = optionUpdate("4");
        assertThatThrownBy(() -> handler.execute(cr, system)).isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("app|LIMIT");
        verify(instances, never()).updateServiceInstanceToVersion(any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void passwordOptionsAreSecretAlsoIfTheRequestNamesOnlyTheInstance() throws Exception {
        var versions = mock(ServiceOfferingVersionHandler.class);
        var h = new ServiceChangeRequestActionHandler(orders, instances, versions, jobs, mock(ObjectProvider.class),
                resourceAccess);
        var offering = UUID.randomUUID();
        var from = UUID.randomUUID();
        var to = UUID.randomUUID();
        var before = version("OLD_SECRET");
        var after = version("PASSWORD");
        when(versions.getServiceOfferingVersionById(offering, from)).thenReturn(before);
        when(versions.getServiceOfferingVersionById(offering, to)).thenReturn(after);
        var request = mock(ChangeRequestCreateRequest.class);
        when(request.serviceOptionValues()).thenReturn(List.of(new ServiceOptionValueInput("app|PASSWORD", "s")));

        assertThat(h.secretOptionIds(request, new ResolvedTarget(null, UUID.randomUUID(), null, List.of(), List.of(),
                offering, null, from, to))).containsExactlyInAnyOrder("app|PASSWORD", "app|OLD_SECRET");
    }

    @Test
    void evidenceIsTheNewestCheckOfTheVersionWithTheChangedOptions() throws Exception {
        var versions = mock(ServiceOfferingVersionHandler.class);
        var h = new ServiceChangeRequestActionHandler(orders, instances, versions, jobs, mock(ObjectProvider.class),
                resourceAccess);
        var cr = optionUpdate("5");
        var offering = UUID.randomUUID();
        var to = cr.toVersionId();
        when(cr.serviceOfferingId()).thenReturn(offering);
        when(cr.serviceOptionValues()).thenReturn(List.of(new ServiceOptionValueInput("app|LIMIT", 7),
                new ServiceOptionValueInput("app|PASSWORD", ChangeRequestMapper.MASK)));
        var version = version("PASSWORD");
        when(versions.getServiceOfferingVersionById(offering, to)).thenReturn(version);
        // secret values are not compared
        var options = java.util.Map.of("app|LIMIT", "7");
        when(instances.getLatestVerifiedOrder(version, options)).thenReturn(Optional.empty());
        assertThat(h.evidence(cr)).isEmpty();

        var order = new org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrder(UUID.randomUUID());
        order.setVerificationState(VerificationState.PASSED);
        when(instances.getLatestVerifiedOrder(version, options)).thenReturn(Optional.of(order));
        assertThat(h.evidence(cr)).singleElement().satisfies(e -> {
            assertThat(e.type()).isEqualTo("POST_DEPLOYMENT_CHECK");
            assertThat(e.status()).isEqualTo(EvidenceStatus.PASSED);
            assertThat(e.ref()).isEqualTo("service-order:" + order.getId());
        });
        order.setVerificationState(VerificationState.FAILED);
        assertThat(h.evidence(cr)).singleElement().satisfies(e -> assertThat(e.status()).isEqualTo(EvidenceStatus.FAILED));

        when(cr.action()).thenReturn(ChangeRequestAction.UNDEPLOY);
        assertThat(h.evidence(cr)).isEmpty();
    }

    private static ServiceOfferingVersion version(String passwordOption) {
        var version = mock(ServiceOfferingVersion.class);
        when(version.getServiceOptionCategories()).thenReturn(List.of(new ServiceOptionCategory(0L, "App", List.of(
                new ServiceOption("app", passwordOption, passwordOption, "", ServiceOptionType.ENVIRONMENT_VARIABLE, null,
                        ServiceOptionValueType.PASSWORD, false, true)))));
        return version;
    }

    @Test
    void undeploymentRecordsChangeRequestAndApprover() throws Exception {
        when(jobs.find(any())).thenReturn(Optional.empty());
        var cr = changeRequest(ChangeRequestAction.UNDEPLOY);
        handler.execute(cr, system);
        var instance = cr.targetServiceInstanceId();
        var id = cr.id();
        verify(instances).deleteServiceInstanceOfUser(instance, "alice", id, system);
    }

    @Test
    void deployedInstanceBelongsToTheRequestingPersonNotToTheApprover() throws Exception {
        when(jobs.find(any())).thenReturn(Optional.empty());
        var cr = changeRequest(ChangeRequestAction.DEPLOY);
        when(cr.serviceOptionValues()).thenReturn(java.util.List.of());
        when(cr.requester()).thenReturn(new org.eclipse.slm.service_management.features.change_requests.api.Requester(
                "bob", "bob", org.eclipse.slm.service_management.features.change_requests.api.RequesterType.HUMAN));
        var order = org.mockito.ArgumentCaptor.forClass(
                org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrder.class);
        org.mockito.Mockito.doAnswer(inv -> {
            inv.<org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrder>getArgument(2)
                    .setServiceInstanceId(UUID.randomUUID());
            return null;
        }).when(orders).orderServiceOfferingById(any(), any(), any(), any());

        handler.execute(cr, system);

        verify(orders).orderServiceOfferingById(any(), any(), order.capture(), any());
        org.assertj.core.api.Assertions.assertThat(order.getValue().getOwners()).containsExactly("/users/bob");
        org.assertj.core.api.Assertions.assertThat(order.getValue().getOnBehalfOf()).isEqualTo("alice");
        org.assertj.core.api.Assertions.assertThat(order.getValue().getChangeRequestId()).isEqualTo(cr.id());
    }

    private static JwtAuthenticationToken systemToken() {
        var jwt = org.springframework.security.oauth2.jwt.Jwt.withTokenValue("t").header("alg", "none")
                .subject("system-sa").claim("azp", "service_management").build();
        return new JwtAuthenticationToken(jwt, java.util.List.of());
    }

    private ChangeRequest agentDeploy(java.util.Set<String> ownerGroups) {
        var cr = changeRequest(ChangeRequestAction.DEPLOY);
        var resourceId = UUID.randomUUID();
        when(cr.targetResourceId()).thenReturn(resourceId);
        when(cr.requester()).thenReturn(new org.eclipse.slm.service_management.features.change_requests.api.Requester(
                "agent-sa", "agent", org.eclipse.slm.service_management.features.change_requests.api.RequesterType.AGENT));
        when(resourceAccess.currentOwnerGroups(any(), org.mockito.ArgumentMatchers.eq(resourceId))).thenReturn(ownerGroups);
        return cr;
    }

    @Test
    void instanceOfAnAgentBelongsToTheCurrentOwnerGroupsOfTheResourceAndTheAgentMayOnlyOperateIt() {
        var cr = agentDeploy(java.util.Set.of("/groups/maintenance", "/groups/line-1"));
        var access = handler.accessOfDeployment(cr, systemToken());
        org.assertj.core.api.Assertions.assertThat(access.owners())
                .containsExactly("/groups/line-1", "/groups/maintenance");
        org.assertj.core.api.Assertions.assertThat(access.operators()).containsExactly("/users/agent-sa");
    }

    @Test
    void instanceOfAnAgentOnAResourceWithoutOwnerGroupsBelongsToThePersonWhoseRightsWereChecked() {
        var cr = agentDeploy(java.util.Set.of());
        var access = handler.accessOfDeployment(cr, systemToken());
        org.assertj.core.api.Assertions.assertThat(access.owners()).containsExactly("/users/alice");
        org.assertj.core.api.Assertions.assertThat(access.operators()).containsExactly("/users/agent-sa");
    }

    @Test
    void agentWhoseChangeARuleApprovedDoesNotBecomeOwnerOnAResourceWithoutOwnerGroups() {
        var cr = agentDeploy(java.util.Set.of());
        when(cr.executedOnBehalfOf()).thenReturn("agent-sa");
        var access = handler.accessOfDeployment(cr, systemToken());
        org.assertj.core.api.Assertions.assertThat(access.owners()).isEmpty();
        org.assertj.core.api.Assertions.assertThat(access.operators()).containsExactly("/users/agent-sa");
    }

    @Test
    void deploymentFailsClosedIfTheOwnerGroupsCannotBeRead() {
        var cr = agentDeploy(java.util.Set.of());
        when(resourceAccess.currentOwnerGroups(any(), any())).thenThrow(
                new org.springframework.web.server.ResponseStatusException(
                        org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> handler.accessOfDeployment(cr, systemToken()))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }

    @Test
    void undeploymentFailsIfTheInstanceChangedSinceTheDecision() throws Exception {
        var cr = changeRequest(ChangeRequestAction.UNDEPLOY);
        var approvedVersion = UUID.randomUUID();
        when(cr.fromVersionId()).thenReturn(approvedVersion);
        var instance = new org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstance(
                UUID.randomUUID(), java.util.List.of(), java.util.Map.of(), UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), java.util.List.of(), java.util.List.of());
        when(instances.getServiceInstanceOfUser(any(), any())).thenReturn(instance);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> handler.execute(cr, system))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .hasMessageContaining("no longer runs version");
        verify(instances, never()).deleteServiceInstanceOfUser(any(), any(), any(), any());
    }

    private void stubSystemToken() {
        when(system.getToken()).thenReturn(org.springframework.security.oauth2.jwt.Jwt.withTokenValue("system")
                .header("alg", "none").subject("sm").build());
    }

    @Test
    void executionStatusFollowsTheRunningJob() {
        var cr = changeRequest(ChangeRequestAction.UPDATE);
        var run = mock(org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceJobRun.class);
        var jobId = UUID.randomUUID();
        when(run.getAnsibleJobId()).thenReturn(jobId);
        when(jobs.findByChangeRequestId(cr.id())).thenReturn(Optional.of(run));
        var status = handler.executionStatus(cr, system).orElseThrow();
        org.assertj.core.api.Assertions.assertThat(status.progress())
                .isEqualTo(org.eclipse.slm.service_management.features.change_requests.api.spi.ExecutionStatus.Progress.RUNNING);
        org.assertj.core.api.Assertions.assertThat(status.jobId()).isEqualTo(jobId.toString());
    }

    @Test
    void executionStatusAsksTheAnsibleServiceForTheLastJob() {
        stubSystemToken();
        var cr = changeRequest(ChangeRequestAction.UPDATE);
        var jobId = UUID.randomUUID();
        when(cr.jobIds()).thenReturn(java.util.List.of(jobId.toString()));
        when(jobs.findByChangeRequestId(any())).thenReturn(Optional.empty());
        when(jobs.jobStatus("system", jobId)).thenReturn(
                Optional.of(org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus.FAILED));
        org.assertj.core.api.Assertions.assertThat(handler.executionStatus(cr, system).orElseThrow().progress())
                .isEqualTo(org.eclipse.slm.service_management.features.change_requests.api.spi.ExecutionStatus.Progress.FAILED);

        when(jobs.jobStatus("system", jobId)).thenReturn(
                Optional.of(org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus.RUNNING));
        org.assertj.core.api.Assertions.assertThat(handler.executionStatus(cr, system).orElseThrow().progress())
                .isEqualTo(org.eclipse.slm.service_management.features.change_requests.api.spi.ExecutionStatus.Progress.RUNNING);

        when(jobs.jobStatus("system", jobId)).thenReturn(Optional.empty());
        org.assertj.core.api.Assertions.assertThat(handler.executionStatus(cr, system).orElseThrow().progress())
                .isEqualTo(org.eclipse.slm.service_management.features.change_requests.api.spi.ExecutionStatus.Progress.LOST);

        when(jobs.jobStatus("system", jobId)).thenThrow(new org.eclipse.slm.ansible_service.service.client
                .AnsibleJobRejectedException(503, null));
        org.assertj.core.api.Assertions.assertThat(handler.executionStatus(cr, system)).isEmpty();
    }

    @Test
    void executionWithoutJobIsLostUnlessItWaitsForAWindow() {
        var cr = changeRequest(ChangeRequestAction.UPDATE);
        when(jobs.findByChangeRequestId(any())).thenReturn(Optional.empty());
        org.assertj.core.api.Assertions.assertThat(handler.executionStatus(cr, system).orElseThrow().progress())
                .isEqualTo(org.eclipse.slm.service_management.features.change_requests.api.spi.ExecutionStatus.Progress.LOST);

        var gated = mock(org.eclipse.slm.service_management.features.service_deployment.impl.gates.GatedServiceJobJpaRepository.class);
        var waiting = new org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedServiceJob();
        waiting.setState(org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedJobState.WAITING);
        when(gated.findByChangeRequestId(cr.id())).thenReturn(java.util.List.of(waiting));
        handler.setGatedJobs(gated);
        org.assertj.core.api.Assertions.assertThat(handler.executionStatus(cr, system).orElseThrow().progress())
                .isEqualTo(org.eclipse.slm.service_management.features.change_requests.api.spi.ExecutionStatus.Progress.RUNNING);
    }

    private ServiceInstance existingInstance() throws Exception {
        var instance = new ServiceInstance(UUID.randomUUID(), List.of(), java.util.Map.of(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), List.of(), List.of());
        when(instances.getServiceInstanceOfUser(any(), any(), any())).thenReturn(instance);
        return instance;
    }

    private static ChangeRequestCreateRequest requestFor(ChangeRequestAction action, UUID instanceId, UUID toVersion) {
        var request = mock(ChangeRequestCreateRequest.class);
        when(request.action()).thenReturn(action);
        when(request.targetServiceInstanceId()).thenReturn(instanceId);
        when(request.toVersionId()).thenReturn(toVersion);
        return request;
    }

    @Test
    void proposingAnUpdateRunsTheDependencyCheckAndRejectsWhatEnforcementRejects() throws Exception {
        var instance = existingInstance();
        var versions = mock(ServiceOfferingVersionHandler.class);
        var target = mock(ServiceOfferingVersion.class);
        var toVersion = UUID.randomUUID();
        when(versions.getServiceOfferingVersionById(any(), org.mockito.ArgumentMatchers.eq(toVersion))).thenReturn(target);
        var h = new ServiceChangeRequestActionHandler(orders, instances, versions, jobs, mock(ObjectProvider.class),
                resourceAccess);
        var conflict = new ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT, "dependency");
        org.mockito.Mockito.doThrow(conflict).when(instances).enforceVersionChangeDependencies(
                org.mockito.ArgumentMatchers.eq(instance), org.mockito.ArgumentMatchers.eq(target), any());
        var request = requestFor(ChangeRequestAction.UPDATE, instance.getId(), toVersion);

        assertThatThrownBy(() -> h.resolve(request, systemToken())).isSameAs(conflict);
    }

    @Test
    void proposingAnUndeploymentRunsTheDependencyCheckOfTheRemoval() throws Exception {
        var instance = existingInstance();
        var conflict = new ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT, "dependency");
        org.mockito.Mockito.doThrow(conflict).when(instances).enforceRemovalDependencies(
                org.mockito.ArgumentMatchers.eq(instance), any());
        var request = requestFor(ChangeRequestAction.UNDEPLOY, instance.getId(), null);

        assertThatThrownBy(() -> handler.resolve(request, systemToken())).isSameAs(conflict);
    }

    @Test
    void undeploymentWithoutViolationsResolves() throws Exception {
        var instance = existingInstance();
        var request = requestFor(ChangeRequestAction.UNDEPLOY, instance.getId(), null);

        assertThat(handler.resolve(request, systemToken()).targetServiceInstanceId()).isEqualTo(instance.getId());
        verify(instances).enforceRemovalDependencies(org.mockito.ArgumentMatchers.eq(instance), any());
    }
}
