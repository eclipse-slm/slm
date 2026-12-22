package org.eclipse.slm.resource_management.features.capabilities;

import org.eclipse.slm.resource_management.features.capabilities.gitimport.CapabilityGitImporter;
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
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Who may create, import and delete capabilities, with method security as in the service: only admins and API keys.
 */
@SpringJUnitWebConfig(CapabilityRestControllerAuthorizationTest.Config.class)
class CapabilityRestControllerAuthorizationTest {

    private static final String BASE = "/resources";

    @Configuration
    @EnableWebMvc
    @EnableMethodSecurity(proxyTargetClass = true)
    static class Config {
        @Bean
        CapabilitiesManager capabilitiesManager() {
            return mock(CapabilitiesManager.class);
        }

        @Bean
        CapabilityGitImporter capabilityGitImporter() {
            return mock(CapabilityGitImporter.class);
        }

        @Bean
        CapabilitiesRestController capabilitiesRestController(CapabilitiesManager manager, CapabilityGitImporter importer) {
            return new CapabilitiesRestController(manager, importer);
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
    private CapabilitiesManager manager;

    @Autowired
    private CapabilityGitImporter importer;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        reset(manager, importer);
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private static void login(String... authorities) {
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("u", "p", authorities));
    }

    private static String capabilityJson() throws Exception {
        return Files.readString(Path.of("src/test/resources/gitimport/capability.json"), StandardCharsets.UTF_8);
    }

    private MockHttpServletRequestBuilder create() throws Exception {
        return post(BASE + "/capabilities").contentType(MediaType.APPLICATION_JSON).content(capabilityJson());
    }

    private MockHttpServletRequestBuilder importFromGit() {
        return post(BASE + "/capabilities/import-from-git").contentType(MediaType.APPLICATION_JSON)
                .content("{\"repositoryUrl\":\"https://github.com/eclipse-slm/slm-dc-docker.git\",\"branch\":\"1.0.0\"}");
    }

    private MockHttpServletRequestBuilder remove() {
        return delete(BASE + "/capabilities/" + UUID.randomUUID());
    }

    @Test
    void userCannotCreateImportOrDelete() throws Exception {
        login("ROLE_slm-user");

        mockMvc.perform(create()).andExpect(status().isForbidden());
        mockMvc.perform(importFromGit()).andExpect(status().isForbidden());
        mockMvc.perform(remove()).andExpect(status().isForbidden());

        verify(manager, never()).addCapability(any());
        verify(manager, never()).deleteCapability(any());
        verify(importer, never()).importCapability(any());
    }

    @Test
    void adminCanCreateImportAndDelete() throws Exception {
        login("ROLE_slm-user", "ROLE_slm-admin");

        mockMvc.perform(create()).andExpect(status().isCreated());
        mockMvc.perform(importFromGit()).andExpect(status().isOk());
        mockMvc.perform(remove()).andExpect(status().isNotFound());

        verify(manager).addCapability(any());
        verify(importer).importCapability(any());
    }

    @Test
    void apiKeyCanCreateImportAndDelete() throws Exception {
        login("API_KEY");

        mockMvc.perform(create()).andExpect(status().isCreated());
        mockMvc.perform(importFromGit()).andExpect(status().isOk());
        mockMvc.perform(remove()).andExpect(status().isNotFound());
    }
}
