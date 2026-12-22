package org.eclipse.slm.service_management.features.change_requests.impl;

import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequest;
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
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Who may call which operation of the change request and change management APIs, through the web layer with method
 * security as in the service: persons with {@code slm-user}, administrators for emergency, archive and settings, and
 * never the shared API key (it identifies nobody, so it can neither request nor decide a change).
 */
@SpringJUnitWebConfig(ChangeRequestsRestSecurityTest.Config.class)
class ChangeRequestsRestSecurityTest {

    private static final String CR = "/change-requests";
    private static final String CM = "/change-management";

    @Configuration
    @EnableWebMvc
    @EnableMethodSecurity(proxyTargetClass = true)
    static class Config {

        @Bean
        ChangeRequestService changeRequestService() {
            return mock(ChangeRequestService.class);
        }

        @Bean
        RiskClassService riskClassService() {
            return mock(RiskClassService.class);
        }

        @Bean
        ChangeControlService changeControlService() {
            return mock(ChangeControlService.class);
        }

        @Bean
        ChangeRequestsRestController changeRequestsRestController(ChangeRequestService service) {
            return new ChangeRequestsRestController(service);
        }

        @Bean
        ChangeManagementRestController changeManagementRestController(RiskClassService riskClasses,
                                                                      ChangeControlService changeControl,
                                                                      ChangeRequestService service) {
            return new ChangeManagementRestController(riskClasses, changeControl, service);
        }

        @Bean
        SecurityAdvice securityAdvice() {
            return new SecurityAdvice();
        }
    }

    /** In the service the security filter chain answers 401/403; there is none in this test. */
    @RestControllerAdvice
    static class SecurityAdvice {

        @ExceptionHandler(AccessDeniedException.class)
        ResponseEntity<Void> denied() {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }

        @ExceptionHandler(AuthenticationCredentialsNotFoundException.class)
        ResponseEntity<Void> unauthenticated() {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
    }

    @Autowired
    WebApplicationContext context;

    @Autowired
    ChangeRequestService service;

    @Autowired
    ChangeControlService changeControl;

    MockMvc mvc;

    @BeforeEach
    void setUp() {
        this.mvc = MockMvcBuilders.webAppContextSetup(this.context).build();
        reset(this.service, this.changeControl);
        when(this.service.list(any(), any(), any(), anyBoolean(), anyBoolean(), anyInt(), anyInt()))
                .thenReturn(new ChangeRequestService.Page(List.of(), 0));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private static void person(String... roles) {
        var jwt = Jwt.withTokenValue("t").header("alg", "none").subject("person")
                .claim("preferred_username", "person").claim("azp", "ui").build();
        authenticate(new JwtAuthenticationToken(jwt,
                Stream.of(roles).map(r -> new SimpleGrantedAuthority("ROLE_" + r)).toList()));
    }

    /** What the API key filter of the service sets for a matching {@code X-API-KEY}. */
    private static void apiKey() {
        authenticate(new UsernamePasswordAuthenticationToken("apiKeyUser", null,
                List.of(new SimpleGrantedAuthority("API_KEY"))));
    }

    private static void authenticate(Authentication authentication) {
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String body) {
        return request.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    @Test
    void personsListChangeRequestsWithTotalCount() throws Exception {
        person("slm-user");
        this.mvc.perform(get(CR).param("page", "0").param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(header().string(ChangeRequestsRestController.TOTAL_COUNT_HEADER, "0"));
        verify(this.service).list(any(), any(), any(), anyBoolean(), anyBoolean(), eq(0), eq(10));
    }

    @Test
    void pageSizeIsCapped() throws Exception {
        person("slm-user");
        this.mvc.perform(get(CR).param("size", "100000")).andExpect(status().isOk());
        verify(this.service).list(any(), any(), any(), anyBoolean(), anyBoolean(), eq(0),
                eq(ChangeRequestService.MAX_PAGE_SIZE));
    }

    @Test
    void apiKeyCanNeitherReadNorRequestNorDecide() throws Exception {
        apiKey();
        var id = UUID.randomUUID();
        this.mvc.perform(get(CR)).andExpect(status().isForbidden());
        this.mvc.perform(get(CR + "/" + id)).andExpect(status().isForbidden());
        this.mvc.perform(json(post(CR), "{\"action\":\"UPDATE\"}")).andExpect(status().isForbidden());
        this.mvc.perform(post(CR + "/" + id + "/approve")).andExpect(status().isForbidden());
        this.mvc.perform(post(CR + "/" + id + "/execute")).andExpect(status().isForbidden());
        this.mvc.perform(json(post(CR + "/emergency"), "{\"action\":\"UPDATE\"}")).andExpect(status().isForbidden());
        this.mvc.perform(get(CM + "/risk-classes")).andExpect(status().isForbidden());
        this.mvc.perform(get(CM + "/settings")).andExpect(status().isForbidden());
        verifyNoInteractions(this.service, this.changeControl);
    }

    @Test
    void withoutAuthenticationNothingIsServed() throws Exception {
        this.mvc.perform(get(CR)).andExpect(status().isUnauthorized());
        this.mvc.perform(post(CR + "/" + UUID.randomUUID() + "/approve")).andExpect(status().isUnauthorized());
        verifyNoInteractions(this.service);
    }

    @Test
    void emergencyAndArchiveOnlyForAdministrators() throws Exception {
        person("slm-user", "slm-operator", "slm-approver");
        this.mvc.perform(json(post(CR + "/emergency"), "{\"action\":\"UPDATE\"}")).andExpect(status().isForbidden());
        this.mvc.perform(json(post(CR + "/archive"), "[]")).andExpect(status().isForbidden());
        this.mvc.perform(json(post(CR + "/archive/by-filter"), "{\"before\":\"2026-12-01T00:00:00Z\"}"))
                .andExpect(status().isForbidden());
        verify(this.service, never()).executeEmergency(any(), any());
        verify(this.service, never()).archive(any(), any());
        verify(this.service, never()).archiveByFilter(any(), anyBoolean(), any());

        person("slm-user", "slm-admin");
        when(this.service.executeEmergency(any(), any())).thenReturn(mock(ChangeRequest.class));
        this.mvc.perform(json(post(CR + "/emergency"), "{\"action\":\"UPDATE\"}")).andExpect(status().isCreated());
        this.mvc.perform(json(post(CR + "/archive"), "[]")).andExpect(status().isOk());
        when(this.service.archiveByFilter(any(), anyBoolean(), any()))
                .thenReturn(new ChangeRequestService.ArchiveResult(3, 3));
        this.mvc.perform(json(post(CR + "/archive/by-filter"), "{\"before\":\"2026-12-01T00:00:00Z\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.archived").value(3));
    }

    @Test
    void settingsAndRiskClassesAreChangedOnlyByAdministrators() throws Exception {
        person("slm-user", "slm-operator", "slm-approver");
        this.mvc.perform(json(put(CM + "/settings"), "{\"enabledGlobally\":true,\"executeOnApproval\":false,\"defaultRiskClass\":2,\"approvalValidityHours\":24,\"agentRollbacksPerDay\":1}"))
                .andExpect(status().isForbidden());
        this.mvc.perform(json(put(CM + "/risk-classes/1"), "{\"level\":1,\"name\":\"x\",\"requiredApprovals\":1,\"agentsMayPropose\":true,\"autoApprove\":true}")).andExpect(status().isForbidden());
        verify(this.changeControl, never()).saveSettings(any());
    }
}
