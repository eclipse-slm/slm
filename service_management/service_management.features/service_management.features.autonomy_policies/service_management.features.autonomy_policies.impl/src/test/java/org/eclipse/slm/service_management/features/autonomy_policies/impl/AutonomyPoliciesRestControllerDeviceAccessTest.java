package org.eclipse.slm.service_management.features.autonomy_policies.impl;

import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyLevel;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyLevelState;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicy;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicyStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Who may call which operation of the autonomy policies API, with method security as in the service: devices only
 * within their own service instance, persons and API keys as before.
 */
@SpringJUnitWebConfig(AutonomyPoliciesRestControllerDeviceAccessTest.Config.class)
class AutonomyPoliciesRestControllerDeviceAccessTest {

    private static final UUID INSTANCE_A = UUID.randomUUID();
    private static final UUID INSTANCE_B = UUID.randomUUID();
    private static final UUID POLICY_A = UUID.randomUUID();
    private static final UUID POLICY_B = UUID.randomUUID();
    private static final String BASE = "/autonomy-policies";

    @Configuration
    @EnableWebMvc
    @EnableMethodSecurity(proxyTargetClass = true)
    static class Config {

        @Bean
        AutonomyPolicyService autonomyPolicyService() {
            return mock(AutonomyPolicyService.class);
        }

        @Bean
        DevicePolicyAccess devicePolicyAccess(AutonomyPolicyService service) {
            return new DevicePolicyAccess(service);
        }

        @Bean
        AutonomyPoliciesRestController autonomyPoliciesRestController(AutonomyPolicyService service,
                                                                       DevicePolicyAccess access) {
            return new AutonomyPoliciesRestController(service, access);
        }

        @Bean
        AccessDeniedAdvice accessDeniedAdvice() {
            return new AccessDeniedAdvice();
        }
    }

    /** In the service the security filter chain answers 403; there is none in this test. */
    @RestControllerAdvice
    static class AccessDeniedAdvice {
        @ExceptionHandler(AccessDeniedException.class)
        ResponseEntity<Void> accessDenied() {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
    }

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private AutonomyPolicyService service;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        reset(service);
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
        when(service.policyCoversServiceInstance(any(), any())).thenReturn(false);
        when(service.policyCoversServiceInstance(POLICY_A, INSTANCE_A)).thenReturn(true);
        when(service.versionCoversServiceInstance(any(), anyInt(), any())).thenReturn(false);
        when(service.versionCoversServiceInstance(POLICY_A, 1, INSTANCE_A)).thenReturn(true);
        when(service.getEffectivePolicy(any(), any())).thenReturn(Optional.of(policy(POLICY_A)));
        when(service.getVersion(any(), anyInt())).thenAnswer(i -> policy(i.getArgument(0)));
        when(service.getLatestVersions()).thenReturn(List.of(policy(POLICY_A), policy(POLICY_B)));
        when(service.getLevel(any())).thenAnswer(i -> level(i.getArgument(0), AutonomyLevel.ENVELOPE));
        when(service.setLevel(any(), any(), any())).thenAnswer(i -> level(i.getArgument(0), i.getArgument(1)));
        when(service.getGlobalLevel()).thenReturn(level(AutonomyPolicyService.GLOBAL_LEVEL_ID, AutonomyLevel.ENVELOPE));
        when(service.setGlobalLevel(any(), any()))
                .thenAnswer(i -> level(AutonomyPolicyService.GLOBAL_LEVEL_ID, i.getArgument(0)));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private static AutonomyPolicy policy(UUID policyId) {
        return new AutonomyPolicy(policyId, 1, AutonomyPolicyStatus.APPROVED, "hash-" + policyId, "author",
                Instant.EPOCH, "approver", Instant.EPOCH, null);
    }

    private static AutonomyLevelState level(UUID policyId, AutonomyLevel level) {
        return new AutonomyLevelState(policyId, level, null, null, null);
    }

    private org.springframework.test.web.servlet.ResultActions perform(Authentication caller,
                                                                       MockHttpServletRequestBuilder request)
            throws Exception {
        SecurityContextHolder.getContext().setAuthentication(caller);
        return mockMvc.perform(request);
    }

    private static MockHttpServletRequestBuilder setLevel(String path, AutonomyLevel level) {
        return put(path).contentType(MediaType.APPLICATION_JSON).content("{\"level\":\"" + level + "\"}");
    }

    // ---------------------------------------------------------------- devices

    @Test
    void deviceReadsTheEffectivePolicyOfItsOwnInstance() throws Exception {
        perform(DeviceTokens.device(INSTANCE_A), get(BASE + "/effective").param("serviceInstanceId", INSTANCE_A.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.policyId").value(POLICY_A.toString()))
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.contentHash").value("hash-" + POLICY_A));
    }

    @Test
    void deviceMayNotReadTheEffectivePolicyOfAnotherInstance() throws Exception {
        perform(DeviceTokens.device(INSTANCE_A), get(BASE + "/effective").param("serviceInstanceId", INSTANCE_B.toString()))
                .andExpect(status().isForbidden());
        perform(DeviceTokens.device(INSTANCE_A), get(BASE + "/effective").param("resourceId", UUID.randomUUID().toString()))
                .andExpect(status().isForbidden());
        verify(service, never()).getEffectivePolicy(any(), any());
    }

    @Test
    void deviceNotBoundToAnInstanceMayNotReadTheEffectivePolicy() throws Exception {
        perform(DeviceTokens.jwt("edge-guard", "slm-device"),
                get(BASE + "/effective").param("serviceInstanceId", INSTANCE_A.toString()))
                .andExpect(status().isForbidden());
    }

    @Test
    void deviceReadsAVersionOfAPolicyCoveringItsInstance() throws Exception {
        perform(DeviceTokens.device(INSTANCE_A), get(BASE + "/" + POLICY_A + "/versions/1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.contentHash").value("hash-" + POLICY_A));
    }

    @Test
    void deviceMayNotReadAVersionOfAPolicyNotCoveringItsInstance() throws Exception {
        perform(DeviceTokens.device(INSTANCE_A), get(BASE + "/" + POLICY_B + "/versions/1"))
                .andExpect(status().isForbidden());
        verify(service, never()).getVersion(any(), anyInt());
    }

    @Test
    void deviceReadsTheLevelOfAPolicyCoveringItsInstance() throws Exception {
        perform(DeviceTokens.device(INSTANCE_A), get(BASE + "/" + POLICY_A + "/autonomy-level"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.level").value("ENVELOPE"));
        perform(DeviceTokens.device(INSTANCE_A), get(BASE + "/" + POLICY_B + "/autonomy-level"))
                .andExpect(status().isForbidden());
    }

    @Test
    void deviceLowersTheLevel() throws Exception {
        perform(DeviceTokens.device(INSTANCE_A), setLevel(BASE + "/" + POLICY_A + "/autonomy-level",
                AutonomyLevel.PROPOSE_ONLY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.level").value("PROPOSE_ONLY"));
        verify(service).setLevel(eq(POLICY_A), eq(AutonomyLevel.PROPOSE_ONLY), any());
    }

    @Test
    void deviceMayNotRaiseTheLevel() throws Exception {
        when(service.getLevel(POLICY_A)).thenReturn(level(POLICY_A, AutonomyLevel.PROPOSE_ONLY));

        perform(DeviceTokens.device(INSTANCE_A), setLevel(BASE + "/" + POLICY_A + "/autonomy-level",
                AutonomyLevel.ENVELOPE))
                .andExpect(status().isForbidden());
        verify(service, never()).setLevel(any(), any(), any());
    }

    @Test
    void deviceMayNotLowerTheLevelOfAPolicyNotCoveringItsInstance() throws Exception {
        perform(DeviceTokens.device(INSTANCE_A), setLevel(BASE + "/" + POLICY_B + "/autonomy-level",
                AutonomyLevel.PROPOSE_ONLY))
                .andExpect(status().isForbidden());
        verify(service, never()).setLevel(any(), any(), any());
    }

    @Test
    void deviceHasNoAccessToTheGlobalKillSwitch() throws Exception {
        perform(DeviceTokens.device(INSTANCE_A), get(BASE + "/global-autonomy-level"))
                .andExpect(status().isForbidden());
        perform(DeviceTokens.device(INSTANCE_A), setLevel(BASE + "/global-autonomy-level", AutonomyLevel.PROPOSE_ONLY))
                .andExpect(status().isForbidden());
        verify(service, never()).setGlobalLevel(any(), any());
    }

    @Test
    void deviceMayNotListOrModifyPolicies() throws Exception {
        var device = DeviceTokens.device(INSTANCE_A);
        var json = MediaType.APPLICATION_JSON;
        perform(device, get(BASE)).andExpect(status().isForbidden());
        perform(device, get(BASE + "/schema")).andExpect(status().isForbidden());
        perform(device, post(BASE).contentType(json).content("{}")).andExpect(status().isForbidden());
        perform(device, get(BASE + "/" + POLICY_A + "/versions")).andExpect(status().isForbidden());
        perform(device, put(BASE + "/" + POLICY_A + "/draft").contentType(json).content("{}"))
                .andExpect(status().isForbidden());
        perform(device, post(BASE + "/" + POLICY_A + "/versions/1/approve").param("contentHash", "h"))
                .andExpect(status().isForbidden());
        perform(device, post(BASE + "/" + POLICY_A + "/revoke")).andExpect(status().isForbidden());
        perform(device, get(BASE + "/" + POLICY_A + "/audit")).andExpect(status().isForbidden());
        perform(device, post(BASE + "/evaluate").contentType(json).content("{}")).andExpect(status().isForbidden());
    }

    @Test
    void deviceRoleWinsOverSlmUser() throws Exception {
        perform(DeviceTokens.device(INSTANCE_A, "slm-user"), get(BASE)).andExpect(status().isForbidden());
        perform(DeviceTokens.device(INSTANCE_A, "slm-user"), get(BASE + "/" + POLICY_B + "/versions/1"))
                .andExpect(status().isForbidden());
    }

    // ---------------------------------------------------------------- persons and API keys keep their access

    @Test
    void userKeepsItsAccess() throws Exception {
        var user = DeviceTokens.user("slm-user");
        perform(user, get(BASE)).andExpect(status().isOk());
        perform(user, get(BASE + "/effective").param("resourceId", UUID.randomUUID().toString()))
                .andExpect(status().isOk());
        perform(user, get(BASE + "/" + POLICY_B + "/versions/1")).andExpect(status().isOk());
        perform(user, get(BASE + "/" + POLICY_B + "/autonomy-level")).andExpect(status().isOk());
        perform(user, get(BASE + "/global-autonomy-level")).andExpect(status().isOk());
        perform(user, setLevel(BASE + "/global-autonomy-level", AutonomyLevel.PROPOSE_ONLY)).andExpect(status().isOk());
        // raising is decided by the service (right to approve), not refused up front
        when(service.getLevel(POLICY_B)).thenReturn(level(POLICY_B, AutonomyLevel.PROPOSE_ONLY));
        perform(user, setLevel(BASE + "/" + POLICY_B + "/autonomy-level", AutonomyLevel.ENVELOPE))
                .andExpect(status().isOk());
        verify(service).setLevel(eq(POLICY_B), eq(AutonomyLevel.ENVELOPE), any());
    }

    @Test
    void apiKeyKeepsItsAccess() throws Exception {
        perform(DeviceTokens.apiKey(), get(BASE)).andExpect(status().isOk());
        perform(DeviceTokens.apiKey(), get(BASE + "/" + POLICY_B + "/versions/1")).andExpect(status().isOk());
        perform(DeviceTokens.apiKey(), get(BASE + "/global-autonomy-level")).andExpect(status().isOk());
    }

    @Test
    void callersWithoutRoleAreDenied() throws Exception {
        perform(DeviceTokens.user(), get(BASE)).andExpect(status().isForbidden());
        perform(DeviceTokens.user(), get(BASE + "/effective").param("serviceInstanceId", INSTANCE_A.toString()))
                .andExpect(status().isForbidden());
    }
}
