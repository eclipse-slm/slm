package org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferings;

import org.eclipse.slm.service_management.features.service_offerings.impl.servicevendors.ServiceVendorGuard;
import org.eclipse.slm.common.keycloak.config.KeycloakAdminClient;
import org.eclipse.slm.service_management.common.impl.AbstractRestControllerIT;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceOffering;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceOfferingGitRepository;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.ServiceOfferingNotFoundException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersion;
import org.eclipse.slm.service_management.features.service_offerings.api.servicevendors.ServiceVendor;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions.ServiceOfferingVersionHandler;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions.ServiceOfferingVersionsRestController;
import org.eclipse.slm.service_management.features.service_offerings.impl.servicevendors.ServiceVendorJpaRepository;
import org.eclipse.slm.service_management.features.service_offerings.impl.servicevendors.ServiceVendorRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest({ServiceOfferingRestController.class, ServiceOfferingVersionsRestController.class})
@ContextConfiguration(classes = {ServiceOfferingRestController.class, ServiceOfferingVersionsRestController.class,
        ServiceOfferingWriteGuard.class, ServiceVendorGuard.class, ServiceVendorRepository.class})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DisplayName("REST API | Who may change service offerings and versions")
class ServiceOfferingWritePermissionsTest extends AbstractRestControllerIT {

    private static final UUID VENDOR = UUID.randomUUID();
    private static final UUID OTHER_VENDOR = UUID.randomUUID();
    private static final UUID OFFERING = UUID.randomUUID();
    private static final UUID UNKNOWN_OFFERING = UUID.randomUUID();
    private static final UUID VERSION = UUID.randomUUID();
    private static final String OFFERING_PATH = "/services/offerings/" + OFFERING;
    private static final String VERSION_PATH = OFFERING_PATH + "/versions/" + VERSION;
    private static final String BOM = "{\"bomFormat\":\"CycloneDX\",\"specVersion\":\"1.6\",\"components\":[]}";
    private static final String VERSION_JSON = """
            {"serviceOfferingId": "%s", "version": "1.0.0", "billOfMaterials": "{}", "deploymentDefinition":
             {"deploymentType": "DOCKER_CONTAINER", "imageRepository": "nginx", "imageTag": "1"}}""".formatted(UUID.randomUUID());

    /** Every endpoint that writes, and whether the initializer (API key) needs it. */
    enum Write {
        CREATE_OFFERING(false, () -> json(post("/services/offerings"), offeringJson(VENDOR))),
        UPDATE_OFFERING(true, () -> json(put(OFFERING_PATH), offeringJson(VENDOR))),
        CREATE_OFFERING_WITH_ID(true, () -> json(put("/services/offerings/" + UNKNOWN_OFFERING), offeringJson(VENDOR))),
        DELETE_OFFERING(false, () -> delete(OFFERING_PATH)),
        ADD_GIT_REPOSITORY(false, () -> json(post("/services/offerings/git"), gitJson(VENDOR))),
        CREATE_VERSION(false, () -> json(post(OFFERING_PATH + "/versions"), VERSION_JSON)),
        PUT_VERSION(true, () -> json(put(VERSION_PATH), VERSION_JSON)),
        DELETE_VERSION(false, () -> delete(VERSION_PATH)),
        PUT_REQUIREMENTS(false, () -> json(put(VERSION_PATH + "/requirements"), "[]")),
        UPLOAD_FILE(false, () -> multipart(VERSION_PATH + "/file").file("file", new byte[]{1})),
        PUT_BOM(true, () -> json(put(VERSION_PATH + "/bill-of-materials"), BOM)),
        DELETE_BOM(false, () -> delete(VERSION_PATH + "/bill-of-materials"));

        final boolean apiKey;
        final Supplier<AbstractMockHttpServletRequestBuilder<?>> request;

        Write(boolean apiKey, Supplier<AbstractMockHttpServletRequestBuilder<?>> request) {
            this.apiKey = apiKey;
            this.request = request;
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ServiceOfferingHandler offeringHandler;

    @MockitoBean
    private ServiceOfferingVersionHandler versionHandler;

    @MockitoBean
    private ServiceVendorJpaRepository serviceVendorJpaRepository;

    @MockitoBean
    private KeycloakAdminClient keycloakAdminClient;

    @BeforeEach
    void storedOffering() throws Exception {
        var vendor = new ServiceVendor(VENDOR);
        var offering = new ServiceOffering(OFFERING);
        offering.setServiceVendor(vendor);
        when(offeringHandler.getServiceOfferingById(OFFERING)).thenReturn(offering);
        when(offeringHandler.getServiceOfferingById(UNKNOWN_OFFERING)).thenThrow(new ServiceOfferingNotFoundException(UNKNOWN_OFFERING));
        when(offeringHandler.createServiceOfferingWithAutoGeneratedId(any())).thenReturn(offering);
        when(offeringHandler.createOrUpdateServiceOfferingWithId(any())).thenReturn(offering);
        var gitRepository = new ServiceOfferingGitRepository(UUID.randomUUID(), "https://git.example.com/a.git");
        gitRepository.setServiceOffering(offering);
        when(offeringHandler.addServiceOfferingWithAutoGeneratedIdFromGitRepo(any())).thenReturn(gitRepository);
        var version = new ServiceOfferingVersion(VERSION, offering, "1.0.0", null);
        when(versionHandler.createServiceOfferingVersionWithAutoGeneratedId(any(
                org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersionDTOApi.class)))
                .thenReturn(version);
        when(versionHandler.createOrUpdateServiceOfferingVersionWithId(any(
                org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersionDTOApi.class)))
                .thenReturn(version);
    }

    @ParameterizedTest
    @EnumSource(Write.class)
    void adminMayWrite(Write write) throws Exception {
        perform(write, user(List.of(), "slm-user", "slm-admin"), 200);
    }

    @ParameterizedTest
    @EnumSource(Write.class)
    void developerOfTheVendorMayWrite(Write write) throws Exception {
        perform(write, developerOf(VENDOR), 200);
    }

    @ParameterizedTest
    @EnumSource(Write.class)
    void developerOfAnotherVendorMayNotWrite(Write write) throws Exception {
        perform(write, developerOf(OTHER_VENDOR), 403);
        verifyNoInteractions(versionHandler);
    }

    @ParameterizedTest
    @EnumSource(Write.class)
    void otherUserMayNotWrite(Write write) throws Exception {
        perform(write, user(List.of("/users/abc", "/userGroups/team-a"), "slm-user"), 403);
        verifyNoInteractions(versionHandler);
    }

    @ParameterizedTest
    @EnumSource(Write.class)
    void apiKeyMayOnlyDoWhatTheInitializerNeeds(Write write) throws Exception {
        perform(write, apiKey(), write.apiKey ? 200 : 403);
    }

    @Test
    void offeringCannotBeMovedToOrFromAVendorTheUserDoesNotDevelopFor() throws Exception {
        mockMvc.perform(json(put(OFFERING_PATH), offeringJson(OTHER_VENDOR)).with(developerOf(VENDOR)).with(csrf()))
                .andExpect(status().isForbidden());
        mockMvc.perform(json(put(OFFERING_PATH), offeringJson(OTHER_VENDOR)).with(developerOf(OTHER_VENDOR)).with(csrf()))
                .andExpect(status().isForbidden());
        mockMvc.perform(json(put(OFFERING_PATH), offeringJson(OTHER_VENDOR)).with(developerOf(VENDOR, OTHER_VENDOR)).with(csrf()))
                .andExpect(status().isOk());
    }

    @Test
    void gitRepositoryOfTheRequestIsAlwaysANewOne() throws Exception {
        var storedId = UUID.randomUUID();
        var body = gitJson(VENDOR).replaceFirst("\\{", "{\"id\": \"" + storedId + "\", ");

        mockMvc.perform(json(post("/services/offerings/git"), body).with(developerOf(VENDOR)).with(csrf()))
                .andExpect(status().isOk());

        var repository = ArgumentCaptor.forClass(ServiceOfferingGitRepository.class);
        verify(offeringHandler).addServiceOfferingWithAutoGeneratedIdFromGitRepo(repository.capture());
        assertNotEquals(storedId, repository.getValue().getId());
        assertNull(repository.getValue().getServiceOffering());
        assertEquals(VENDOR, repository.getValue().getServiceVendorId());
        assertEquals("https://git.example.com/a.git", repository.getValue().getRepositoryUrl());
        assertEquals("v.*", repository.getValue().getGitTagRegEx());
    }

    @Test
    void everyUserMayRead() throws Exception {
        var version = new ServiceOfferingVersion(VERSION, null, "1.0.0", null);
        when(versionHandler.getServiceOfferingVersionById(OFFERING, VERSION)).thenReturn(version);
        when(versionHandler.getBillOfMaterials(OFFERING, VERSION)).thenReturn(BOM);

        for (var path : List.of("/services/offerings", OFFERING_PATH + "/versions", VERSION_PATH, VERSION_PATH + "/bill-of-materials")) {
            mockMvc.perform(get(path).with(user(List.of(), "slm-user"))).andExpect(status().isOk());
        }
    }

    @Test
    void onlyThoseWhoMayChangeTheOfferingSeeSecretValues() throws Exception {
        var definition = new org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.filearchive.FileArchiveDeploymentDefinition();
        definition.setSecretVariables(java.util.Map.of("pw", "hunter2"));
        var version = new ServiceOfferingVersion(VERSION, null, "1.0.0", definition);
        when(versionHandler.getServiceOfferingVersionById(OFFERING, VERSION)).thenReturn(version);
        when(versionHandler.getServiceOfferingVersionsOfServiceOffering(OFFERING)).thenReturn(List.of(version));

        for (var path : List.of(OFFERING_PATH + "/versions", VERSION_PATH)) {
            for (var caller : List.of(developerOf(VENDOR), user(List.of(), "slm-user", "slm-admin"), apiKey())) {
                mockMvc.perform(get(path).with(caller)).andExpect(status().isOk())
                        .andExpect(content().string(org.hamcrest.Matchers.containsString("hunter2")));
            }
            for (var caller : List.of(developerOf(OTHER_VENDOR), user(List.of("/userGroups/team-a"), "slm-user"))) {
                mockMvc.perform(get(path).with(caller)).andExpect(status().isOk())
                        .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("hunter2"))))
                        .andExpect(content().string(org.hamcrest.Matchers.containsString("******")));
            }
        }
        assertEquals("hunter2", definition.getSecretVariables().get("pw"));
    }

    private void perform(Write write, RequestPostProcessor caller, int expectedStatus) throws Exception {
        mockMvc.perform(write.request.get().with(caller).with(csrf())).andExpect(status().is(expectedStatus));
    }

    private static RequestPostProcessor developerOf(UUID... vendorIds) {
        return user(java.util.Arrays.stream(vendorIds).map(id -> "/vendor_" + id).toList(), "slm-user");
    }

    private static RequestPostProcessor user(List<String> groups, String... roles) {
        return jwt().jwt(token -> token.claim("groups", new java.util.ArrayList<>(groups)))
                .authorities(java.util.Arrays.stream(roles).map(role -> new SimpleGrantedAuthority("ROLE_" + role)).toArray(SimpleGrantedAuthority[]::new));
    }

    private static RequestPostProcessor apiKey() {
        return authentication(new UsernamePasswordAuthenticationToken("apiKeyUser", null, List.of(new SimpleGrantedAuthority("API_KEY"))));
    }

    private static AbstractMockHttpServletRequestBuilder<?> json(AbstractMockHttpServletRequestBuilder<?> request, String body) {
        return request.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static String offeringJson(UUID vendorId) {
        return """
                {"name": "a", "description": "b", "shortDescription": "c", "serviceCategoryId": 1, "serviceVendorId": "%s"}"""
                .formatted(vendorId);
    }

    private static String gitJson(UUID vendorId) {
        return """
                {"repositoryUrl": "https://git.example.com/a.git", "gitUsername": "", "gitPassword": "", "gitTagRegEx": "v.*",
                 "serviceVendorId": "%s"}""".formatted(vendorId);
    }
}
