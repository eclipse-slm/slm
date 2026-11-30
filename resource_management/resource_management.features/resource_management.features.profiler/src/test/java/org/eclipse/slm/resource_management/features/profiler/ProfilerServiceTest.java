package org.eclipse.slm.resource_management.features.profiler;

import org.eclipse.slm.ansible_service.api.model.AnsibleActionDTO;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobDTO;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobErrorCode;
import org.eclipse.slm.ansible_service.api.model.JobCorrelation;
import org.eclipse.slm.ansible_service.service.client.AnsibleJobRejectedException;
import org.eclipse.slm.ansible_service.service.client.AnsibleJobSubmitter;
import org.eclipse.slm.resource_management.common.exceptions.InvalidActionDefinitionException;
import org.eclipse.slm.resource_management.common.remote_access.ConnectionType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.server.ResponseStatusException;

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

    private ProfilerJpaRepository profilerJpaRepository;
    private AnsibleJobSubmitter ansibleJobSubmitter;
    private ProfilerService profilerService;
    private JwtAuthenticationToken jwtAuthenticationToken;

    @BeforeEach
    void setUp() {
        profilerJpaRepository = mock(ProfilerJpaRepository.class);
        ansibleJobSubmitter = mock(AnsibleJobSubmitter.class);
        profilerService = new ProfilerService(profilerJpaRepository, ansibleJobSubmitter);
        var jwt = Jwt.withTokenValue(USER_TOKEN).header("alg", "none").subject("user-1").claim("scope", "x").build();
        jwtAuthenticationToken = new JwtAuthenticationToken(jwt);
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
    void runProfilerActionSubmitsJobWithProfilerCorrelationAndRawUserToken() {
        var profiler = storedProfiler();
        var job = job();
        when(ansibleJobSubmitter.submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any())).thenReturn(job);

        profilerService.runProfilerAction(profiler.getId(), jwtAuthenticationToken);

        var actionCaptor = ArgumentCaptor.forClass(AnsibleActionDTO.class);
        var correlationCaptor = ArgumentCaptor.forClass(JobCorrelation.class);
        verify(ansibleJobSubmitter).submit(eq(USER_TOKEN), actionCaptor.capture(), isNull(), isNull(),
                eq(Map.of()), eq(Map.of()), correlationCaptor.capture());
        assertThat(actionCaptor.getValue()).isEqualTo(action().toDto());
        assertThat(actionCaptor.getValue().connectionTypes()).containsExactly("ssh");
        assertThat(actionCaptor.getValue().timeoutMinutes()).isEqualTo(15);
        assertThat(correlationCaptor.getValue()).isEqualTo(new JobCorrelation("PROFILER_RUN", profiler.getId().toString()));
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
    void createProfilerPersistsValidProfilerOnly() {
        var profiler = new Profiler();
        profiler.setName("facts");
        profiler.setAction(action());
        when(profilerJpaRepository.save(profiler)).thenReturn(profiler);

        assertThat(profilerService.createProfiler(profiler)).isSameAs(profiler);

        verify(profilerJpaRepository).save(profiler);
        verifyNoInteractions(ansibleJobSubmitter);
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
