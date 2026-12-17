package org.eclipse.slm.service_management.features.autonomy_policies.impl;

import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyLevel;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyLevelState;
import org.eclipse.slm.service_management.features.autonomy_policies.api.exceptions.AutonomyPolicyForbiddenException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class DevicePolicyAccessTest {

    private static final UUID INSTANCE_A = UUID.randomUUID();
    private static final UUID INSTANCE_B = UUID.randomUUID();
    private static final UUID POLICY_A = UUID.randomUUID();
    private static final UUID POLICY_B = UUID.randomUUID();

    private AutonomyPolicyService service;
    private DevicePolicyAccess access;

    @BeforeEach
    void setUp() {
        service = mock(AutonomyPolicyService.class);
        access = new DevicePolicyAccess(service);
        when(service.policyCoversServiceInstance(any(), any())).thenReturn(false);
        when(service.policyCoversServiceInstance(POLICY_A, INSTANCE_A)).thenReturn(true);
        when(service.versionCoversServiceInstance(any(), anyInt(), any())).thenReturn(false);
        when(service.versionCoversServiceInstance(POLICY_A, 1, INSTANCE_A)).thenReturn(true);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private static void as(Authentication authentication) {
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }

    private void level(UUID policyId, AutonomyLevel level) {
        when(service.getLevel(policyId)).thenReturn(new AutonomyLevelState(policyId, level, null, null, null));
    }

    @Test
    void deviceReadsTheEffectivePolicyOfItsOwnInstance() {
        as(DeviceTokens.device(INSTANCE_A));

        assertThatCode(() -> access.checkReadEffective(null, INSTANCE_A)).doesNotThrowAnyException();
    }

    @Test
    void deviceDoesNotReadTheEffectivePolicyOfAnotherInstanceOrAResource() {
        as(DeviceTokens.device(INSTANCE_A));

        assertThatThrownBy(() -> access.checkReadEffective(null, INSTANCE_B))
                .isInstanceOf(AutonomyPolicyForbiddenException.class);
        assertThatThrownBy(() -> access.checkReadEffective(null, null))
                .isInstanceOf(AutonomyPolicyForbiddenException.class);
        assertThatThrownBy(() -> access.checkReadEffective(UUID.randomUUID(), INSTANCE_A))
                .isInstanceOf(AutonomyPolicyForbiddenException.class);
    }

    @Test
    void deviceNotBoundToAnInstanceReadsNothing() {
        as(DeviceTokens.jwt("edge-guard", "slm-device"));

        assertThatThrownBy(() -> access.checkReadEffective(null, INSTANCE_A))
                .isInstanceOf(AutonomyPolicyForbiddenException.class);
        assertThatThrownBy(() -> access.checkReadVersion(POLICY_A, 1))
                .isInstanceOf(AutonomyPolicyForbiddenException.class);
        assertThatThrownBy(() -> access.checkReadLevel(POLICY_A))
                .isInstanceOf(AutonomyPolicyForbiddenException.class);
    }

    @Test
    void deviceReadsOnlyVersionsCoveringItsInstance() {
        as(DeviceTokens.device(INSTANCE_A));

        assertThatCode(() -> access.checkReadVersion(POLICY_A, 1)).doesNotThrowAnyException();
        assertThatThrownBy(() -> access.checkReadVersion(POLICY_A, 2))
                .isInstanceOf(AutonomyPolicyForbiddenException.class);
        assertThatThrownBy(() -> access.checkReadVersion(POLICY_B, 1))
                .isInstanceOf(AutonomyPolicyForbiddenException.class);
    }

    @Test
    void deviceReadsTheLevelOnlyOfPoliciesCoveringItsInstance() {
        as(DeviceTokens.device(INSTANCE_A));

        assertThatCode(() -> access.checkReadLevel(POLICY_A)).doesNotThrowAnyException();
        assertThatThrownBy(() -> access.checkReadLevel(POLICY_B))
                .isInstanceOf(AutonomyPolicyForbiddenException.class);
    }

    @Test
    void deviceMayLowerTheLevel() {
        as(DeviceTokens.device(INSTANCE_A));
        level(POLICY_A, AutonomyLevel.ENVELOPE);

        assertThatCode(() -> access.checkSetLevel(POLICY_A, AutonomyLevel.PROPOSE_ONLY)).doesNotThrowAnyException();
        assertThatCode(() -> access.checkSetLevel(POLICY_A, AutonomyLevel.ENVELOPE)).doesNotThrowAnyException();
    }

    @Test
    void deviceMayNeverRaiseTheLevel() {
        as(DeviceTokens.device(INSTANCE_A));
        level(POLICY_A, AutonomyLevel.PROPOSE_ONLY);

        assertThatThrownBy(() -> access.checkSetLevel(POLICY_A, AutonomyLevel.ENVELOPE))
                .isInstanceOf(AutonomyPolicyForbiddenException.class);
    }

    @Test
    void deviceMayNotLowerTheLevelOfAPolicyNotCoveringItsInstance() {
        as(DeviceTokens.device(INSTANCE_A));
        level(POLICY_B, AutonomyLevel.ENVELOPE);

        assertThatThrownBy(() -> access.checkSetLevel(POLICY_B, AutonomyLevel.PROPOSE_ONLY))
                .isInstanceOf(AutonomyPolicyForbiddenException.class);
    }

    @Test
    void personsAndApiKeysAreNotRestricted() {
        for (var caller : new Authentication[]{DeviceTokens.user("slm-user"), DeviceTokens.apiKey()}) {
            as(caller);
            assertThatCode(() -> {
                access.checkReadEffective(UUID.randomUUID(), INSTANCE_B);
                access.checkReadVersion(POLICY_B, 1);
                access.checkReadLevel(POLICY_B);
                access.checkSetLevel(POLICY_B, AutonomyLevel.ENVELOPE);
            }).doesNotThrowAnyException();
        }
        verifyNoInteractions(service);
    }
}
