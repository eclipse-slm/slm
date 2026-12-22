package org.eclipse.slm.resource_management.features.profiler;

import org.eclipse.slm.resource_management.common.target_runtime.ImageSelector;
import org.eclipse.slm.resource_management.common.target_runtime.TargetRuntimeService;
import org.eclipse.slm.ansible_service.api.model.AnsibleActionDTO;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobDTO;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobErrorCode;
import org.eclipse.slm.ansible_service.api.model.JobCorrelation;
import org.eclipse.slm.ansible_service.service.client.AnsibleJobRejectedException;
import org.eclipse.slm.ansible_service.service.client.AnsibleJobSubmitter;
import org.eclipse.slm.resource_management.common.exceptions.InvalidActionDefinitionException;
import org.eclipse.slm.resource_management.common.execution_targets.ExecutionTargetsLookupsFactory;
import org.eclipse.slm.resource_management.common.execution_targets.ExecutionTargetsResolver;
import org.eclipse.slm.resource_management.common.execution_targets.ResourceAddress;
import org.eclipse.slm.resource_management.common.remote_access.ConnectionType;
import org.eclipse.slm.resource_management.common.remote_access.RemoteAccessDTOReadMinimal;
import org.eclipse.slm.resource_management.common.resources.BasicResource;
import org.eclipse.slm.resource_management.common.resources.ResourceJpaRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.server.ResponseStatusException;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ProfilerServiceTest {

    private static final String USER_TOKEN = "user-token-value";

    private static final UUID RESOURCE_A = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    private static final UUID RESOURCE_B = UUID.fromString("00000000-0000-0000-0000-00000000000b");

    private ProfilerJpaRepository profilerJpaRepository;
    private AnsibleJobSubmitter ansibleJobSubmitter;
    private ResourceJpaRepository resourceJpaRepository;
    private ExecutionTargetsResolver.Lookups lookups;
    private ProfilerService profilerService;
    private JwtAuthenticationToken jwtAuthenticationToken;
    private TargetRuntimeService targetRuntimeService;

    @BeforeEach
    void setUp() {
        profilerJpaRepository = mock(ProfilerJpaRepository.class);
        ansibleJobSubmitter = mock(AnsibleJobSubmitter.class);
        resourceJpaRepository = mock(ResourceJpaRepository.class);
        lookups = mock(ExecutionTargetsResolver.Lookups.class);
        var lookupsFactory = mock(ExecutionTargetsLookupsFactory.class);
        when(lookupsFactory.create(any())).thenReturn(lookups);
        targetRuntimeService = mock(TargetRuntimeService.class);
        // no target runtimes known: actions without image variants run with their own image
        when(targetRuntimeService.select(any(), any(), any())).thenAnswer(invocation -> ImageSelector.select(
                invocation.getArgument(0), invocation.getArgument(1), List.of(), List.of()));
        profilerService = new ProfilerService(profilerJpaRepository, ansibleJobSubmitter, resourceJpaRepository,
                lookupsFactory, targetRuntimeService);
        var jwt = Jwt.withTokenValue(USER_TOKEN).header("alg", "none").subject("user-1").claim("scope", "x").build();
        jwtAuthenticationToken = new JwtAuthenticationToken(jwt);
    }

    /** Registers resources with an address and an ssh remote access. */
    private void sshResources(UUID... ids) {
        when(resourceJpaRepository.findAll()).thenReturn(Arrays.stream(ids)
                .map(id -> new BasicResource(id, "host-" + id, "10.0.0.1")).toList());
        for (var id : ids) {
            when(lookups.resourceAddress(id)).thenReturn(Optional.of(new ResourceAddress("10.0.0.1", null)));
            when(lookups.remoteAccesses(id)).thenReturn(List.of(new RemoteAccessDTOReadMinimal(UUID.randomUUID(),
                    UUID.randomUUID(), "u", 22, ConnectionType.ssh, "group/credential")));
        }
    }

    private static AnsibleAction action() {
        var action = new AnsibleAction("https://github.com/eclipse-slm/slm-profiler.git", "main", "profile.yml",
                Set.of(ConnectionType.ssh));
        action.setTimeoutMinutes(15);
        return action;
    }

    private Profiler storedProfiler() {
        var profiler = new Profiler();
        profiler.setName("facts");
        profiler.setPlaybookContract("1.0");
        profiler.setAction(action());
        when(profilerJpaRepository.findById(profiler.getId())).thenReturn(Optional.of(profiler));
        return profiler;
    }

    private static AnsibleJobDTO job() {
        var job = mock(AnsibleJobDTO.class);
        when(job.id()).thenReturn(UUID.randomUUID());
        return job;
    }

    @Test
    void runProfilerActionSubmitsOneJobPerResourceWithProfilerCorrelationAndRawUserToken() {
        var profiler = storedProfiler();
        sshResources(RESOURCE_B, RESOURCE_A);
        var job = job();
        when(ansibleJobSubmitter.submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any())).thenReturn(job);

        profilerService.runProfilerAction(profiler.getId(), jwtAuthenticationToken);

        var actionCaptor = ArgumentCaptor.forClass(AnsibleActionDTO.class);
        var resourceCaptor = ArgumentCaptor.forClass(UUID.class);
        var correlationCaptor = ArgumentCaptor.forClass(JobCorrelation.class);
        verify(ansibleJobSubmitter, times(2)).submit(eq(USER_TOKEN), actionCaptor.capture(), resourceCaptor.capture(),
                isNull(), eq(Map.of()), eq(Map.of()), correlationCaptor.capture());
        assertThat(actionCaptor.getValue()).isEqualTo(action().toDto());
        assertThat(actionCaptor.getValue().connectionTypes()).containsExactly("ssh");
        assertThat(actionCaptor.getValue().timeoutMinutes()).isEqualTo(15);
        assertThat(resourceCaptor.getAllValues()).containsExactly(RESOURCE_A, RESOURCE_B);
        assertThat(correlationCaptor.getAllValues()).containsExactly(
                new JobCorrelation("PROFILER_RUN", profiler.getId() + ":" + RESOURCE_A),
                new JobCorrelation("PROFILER_RUN", profiler.getId() + ":" + RESOURCE_B));
    }

    @Test
    void runProfilerActionSkipsResourcesWithoutMatchingRemoteAccessOrAddress() {
        var profiler = storedProfiler();
        var winOnly = UUID.randomUUID();
        var noAddress = UUID.randomUUID();
        var failing = UUID.randomUUID();
        sshResources(RESOURCE_A);
        when(resourceJpaRepository.findAll()).thenReturn(List.of(new BasicResource(RESOURCE_A, "a", "10.0.0.1"),
                new BasicResource(winOnly, "w", "10.0.0.2"), new BasicResource(noAddress, "n", ""),
                new BasicResource(failing, "f", "10.0.0.3")));
        when(lookups.resourceAddress(winOnly)).thenReturn(Optional.of(new ResourceAddress("10.0.0.2", null)));
        when(lookups.remoteAccesses(winOnly)).thenReturn(List.of(new RemoteAccessDTOReadMinimal(UUID.randomUUID(),
                UUID.randomUUID(), "u", 5986, ConnectionType.WinRM, "group/credential")));
        when(lookups.resourceAddress(noAddress)).thenReturn(Optional.of(new ResourceAddress("", " ")));
        when(lookups.resourceAddress(failing)).thenThrow(new IllegalStateException("denied"));
        var job = job();
        when(ansibleJobSubmitter.submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any())).thenReturn(job);

        profilerService.runProfilerAction(profiler.getId(), jwtAuthenticationToken);

        verify(ansibleJobSubmitter, times(1)).submit(eq(USER_TOKEN), any(), eq(RESOURCE_A), isNull(), anyMap(),
                anyMap(), any());
    }

    @Test
    void runProfilerActionWithoutResourcesSubmitsNothing() {
        var profiler = storedProfiler();
        when(resourceJpaRepository.findAll()).thenReturn(List.of());

        profilerService.runProfilerAction(profiler.getId(), jwtAuthenticationToken);

        verifyNoInteractions(ansibleJobSubmitter);
    }

    @Test
    void runProfilerActionOfUnknownProfilerSubmitsNothing() {
        var id = UUID.randomUUID();
        when(profilerJpaRepository.findById(id)).thenReturn(Optional.empty());

        profilerService.runProfilerAction(id, jwtAuthenticationToken);

        verifyNoInteractions(ansibleJobSubmitter);
    }

    @ParameterizedTest(name = "HTTP {0} ({1}) -> {2}")
    @CsvSource({
            "400, INVALID_REQUEST, 400",
            "400, TOKEN_ACCESS_NOT_SUPPORTED, 400",
            "401, AUTHORIZATION_FAILED, 403",
            "403, AUTHORIZATION_FAILED, 403",
            "404, RESOURCE_NOT_FOUND, 404",
            "429, , 503",
            "500, INTERNAL_ERROR, 503",
            "503, DEPENDENCY_UNAVAILABLE, 503"
    })
    void rejectedSubmissionIsMappedToHttpStatusWithoutResubmission(int status, AnsibleJobErrorCode errorCode,
                                                                    int expectedStatus) {
        var profiler = storedProfiler();
        sshResources(RESOURCE_A);
        when(ansibleJobSubmitter.submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any()))
                .thenThrow(new AnsibleJobRejectedException(status, errorCode));

        assertThatThrownBy(() -> profilerService.runProfilerAction(profiler.getId(), jwtAuthenticationToken))
                .isInstanceOf(ProfilerRunRejectedException.class)
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode().value())
                        .isEqualTo(expectedStatus))
                .hasMessageContaining(profiler.getId().toString())
                .message().doesNotContain(USER_TOKEN);

        verify(ansibleJobSubmitter, times(1)).submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any());
    }

    @Test
    void unknownOutcomeIsTreatedAsAcceptedAndNeverResubmitted() {
        var profiler = storedProfiler();
        sshResources(RESOURCE_A);
        when(ansibleJobSubmitter.submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any()))
                .thenThrow(new AnsibleJobRejectedException(503, AnsibleJobErrorCode.DEPENDENCY_UNAVAILABLE, true));

        assertThatCode(() -> profilerService.runProfilerAction(profiler.getId(), jwtAuthenticationToken))
                .doesNotThrowAnyException();

        verify(ansibleJobSubmitter, times(1)).submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any());
    }

    @Test
    void runAllProfilerActionRunsEveryProfilerAndReportsFirstRejection() {
        var first = storedProfiler();
        var second = storedProfiler();
        sshResources(RESOURCE_A);
        when(profilerJpaRepository.findAll()).thenReturn(List.of(first, second));
        var job = job();
        when(ansibleJobSubmitter.submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any()))
                .thenThrow(new AnsibleJobRejectedException(403, AnsibleJobErrorCode.AUTHORIZATION_FAILED))
                .thenReturn(job);

        assertThatThrownBy(() -> profilerService.runAllProfilerAction(jwtAuthenticationToken))
                .isInstanceOf(ProfilerRunRejectedException.class)
                .hasMessageContaining(first.getId().toString());

        verify(ansibleJobSubmitter, times(2)).submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any());
    }

    @Test
    void rejectionOfOneResourceDoesNotStopTheOthers() {
        var profiler = storedProfiler();
        sshResources(RESOURCE_A, RESOURCE_B);
        var job = job();
        when(ansibleJobSubmitter.submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any()))
                .thenThrow(new AnsibleJobRejectedException(503, AnsibleJobErrorCode.DEPENDENCY_UNAVAILABLE))
                .thenReturn(job);

        assertThatThrownBy(() -> profilerService.runProfilerAction(profiler.getId(), jwtAuthenticationToken))
                .isInstanceOf(ProfilerRunRejectedException.class);

        verify(ansibleJobSubmitter, times(2)).submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any());
    }

    @Test
    void createProfilerPersistsValidProfilerOnly() {
        var profiler = new Profiler();
        profiler.setName("facts");
        profiler.setPlaybookContract("1.0");
        profiler.setAction(action());
        when(profilerJpaRepository.save(profiler)).thenReturn(profiler);

        assertThat(profilerService.createProfiler(profiler)).isSameAs(profiler);

        verify(profilerJpaRepository).save(profiler);
        verifyNoInteractions(ansibleJobSubmitter);
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.NullAndEmptySource
    @org.junit.jupiter.params.provider.ValueSource(strings = {"2.0", "1.99", "x"})
    void createProfilerRejectsMissingOrUnsupportedPlaybookContract(String contract) {
        var profiler = new Profiler();
        profiler.setName("facts");
        profiler.setPlaybookContract(contract);
        profiler.setAction(action());

        assertThatThrownBy(() -> profilerService.createProfiler(profiler))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode().value()).isEqualTo(422))
                .hasMessageContaining("playbook");

        verify(profilerJpaRepository, never()).save(any());
    }

    @Test
    void createProfilerRejectsInvalidAction() {
        var profiler = new Profiler();
        profiler.setName("facts");
        var action = action();
        action.setPlaybook("../profile.yml");
        profiler.setAction(action);

        assertThatThrownBy(() -> profilerService.createProfiler(profiler))
                .isInstanceOf(InvalidActionDefinitionException.class)
                .hasMessageContaining("playbook");

        verify(profilerJpaRepository, never()).save(any());
    }

    @Test
    void createProfilerRejectsTimeoutOutOfRange() {
        var profiler = new Profiler();
        var action = action();
        action.setTimeoutMinutes(241);
        profiler.setAction(action);

        assertThatThrownBy(() -> profilerService.createProfiler(profiler))
                .isInstanceOf(InvalidActionDefinitionException.class)
                .hasMessageContaining("timeoutMinutes");
    }

    @Test
    void deleteProfilerDeletesFromDatabaseOnly() {
        var profiler = storedProfiler();

        profilerService.deleteProfiler(profiler.getId());

        verify(profilerJpaRepository).deleteById(profiler.getId());
        verifyNoInteractions(ansibleJobSubmitter);
    }

    @Test
    void updateProfilerSavesWithPathIdAfterValidation() {
        var stored = storedProfiler();
        var update = new Profiler();
        update.setName("renamed");
        update.setPlaybookContract("1.0");
        update.setAction(action());
        when(profilerJpaRepository.save(update)).thenReturn(update);

        var result = profilerService.updateProfiler(stored.getId(), update);

        assertThat(result.getId()).isEqualTo(stored.getId());
        verify(profilerJpaRepository).save(update);
        verifyNoInteractions(ansibleJobSubmitter);
    }

    @Test
    void updateUnknownProfilerThrowsNotFound() {
        var id = UUID.randomUUID();
        when(profilerJpaRepository.findById(id)).thenReturn(Optional.empty());
        var update = new Profiler();
        update.setAction(action());

        assertThatThrownBy(() -> profilerService.updateProfiler(id, update))
                .isInstanceOf(ProfilerNotFoundException.class);

        verify(profilerJpaRepository, never()).save(any());
    }

    @Test
    void updateProfilerRejectsMissingAction() {
        var stored = storedProfiler();
        var update = new Profiler();

        assertThatThrownBy(() -> profilerService.updateProfiler(stored.getId(), update))
                .isInstanceOf(ProfilerBadRequestException.class);

        verify(profilerJpaRepository, never()).save(any());
    }

    @Test
    void updateProfilerRejectsInvalidAction() {
        var stored = storedProfiler();
        var update = new Profiler();
        var invalid = action();
        invalid.setPlaybook("../profile.yml");
        update.setAction(invalid);

        assertThatThrownBy(() -> profilerService.updateProfiler(stored.getId(), update))
                .isInstanceOf(InvalidActionDefinitionException.class)
                .hasMessageContaining("playbook");

        verify(profilerJpaRepository, never()).save(any());
    }
}
