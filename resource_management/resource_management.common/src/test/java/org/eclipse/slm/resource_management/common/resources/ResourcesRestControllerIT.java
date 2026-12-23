package org.eclipse.slm.resource_management.common.resources;

import tools.jackson.databind.json.JsonMapper;
import com.c4_soft.springaddons.security.oauth2.test.annotations.WithJwt;
import tools.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.WireMockServer;
import org.assertj.core.api.Assertions;
import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.resource_management.common.exceptions.ResourceDefinitionException;
import org.eclipse.slm.resource_management.common.exceptions.ResourceNotFoundException;
import org.eclipse.slm.resource_management.common.resource_types.ResourceTypesManager;
import org.eclipse.slm.resource_management.common.test_utils.AuthorizationHeaderRequestFactory;
import org.junit.jupiter.api.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.wiremock.spring.ConfigureWireMock;
import org.wiremock.spring.EnableWireMock;
import org.wiremock.spring.InjectWireMock;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.client.RestTemplate;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest
@ContextConfiguration(classes = {
        ResourcesRestController.class,
        AuthorizationHeaderRequestFactory.class,
        ResourcesRestControllerITHelper.class,
        RestTemplate.class
})
@ActiveProfiles("test")
@AutoConfigureMockMvc
@EnableWireMock(@ConfigureWireMock(port = 34567))
public class ResourcesRestControllerIT {

    private final static Logger LOG = LoggerFactory.getLogger(ResourcesRestControllerIT.class);

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ResourcesRestController controller;

    @InjectWireMock
    private WireMockServer wireMockServer;

    @Autowired
    private ResourcesRestControllerITHelper resourcesRestControllerITHelper;

    @MockitoBean
    private ResourcesManager resourcesManager;
    @MockitoBean
    private ResourceTypesManager resourceTypesManager;
    @MockitoBean
    private org.eclipse.slm.resource_management.common.aas.ResourceAccess resourceAccess;
    @MockitoBean
    private org.eclipse.slm.resource_management.common.jobguard.RequesterRights requesterRights;

    @AfterEach
    public void afterEach() {
        this.wireMockServer.resetAll();
    }

    @Test
    @DisplayName("Access check returns the readable resources and rejects too many ids")
    public void accessCheck() throws Exception {
        var readable = java.util.UUID.randomUUID();
        var other = java.util.UUID.randomUUID();
        org.mockito.Mockito.when(resourceAccess.readable(java.util.List.of(readable, other)))
                .thenReturn(java.util.Set.of(readable));

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/resources/access-checks")
                        .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt())
                        .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf())
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"resourceIds\":[\"" + readable + "\",\"" + other + "\"]}"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.readable[0]").value(readable.toString()))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.readable.length()").value(1));

        var tooMany = new StringBuilder("{\"resourceIds\":[");
        for (int i = 0; i <= org.eclipse.slm.resource_management.common.resources.ResourceAccessCheckRequest.MAX_RESOURCE_IDS; i++) {
            tooMany.append(i == 0 ? "" : ",").append('"').append(java.util.UUID.randomUUID()).append('"');
        }
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/resources/access-checks")
                        .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt())
                        .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf())
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content(tooMany.append("]}").toString()))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isBadRequest());
    }

    @Test
    @DisplayName("Access details: who may change the resource and its address")
    public void accessDetails() throws Exception {
        var id = UUID.randomUUID();
        when(resourceAccess.accessDetails(java.util.List.of(id))).thenReturn(java.util.List.of(
                new ResourceAccessDetails(id, false, "192.0.2.1", null, "a-1")));
        mockMvc.perform(post("/resources/access-checks/details").with(csrf())
                        .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt())
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"resourceIds\":[\"" + id + "\"]}"))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().json("[{\"id\":\"" + id
                        + "\",\"changeable\":false,\"ip\":\"192.0.2.1\"}]"));
        mockMvc.perform(post("/resources/access-checks/details").with(csrf())
                        .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt())
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON).content("{\"resourceIds\":[null]}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("Access check of another user: only for services of the SLM, 503 if Keycloak cannot be asked")
    public void accessCheckOfUser() throws Exception {
        var accessible = UUID.randomUUID();
        var other = UUID.randomUUID();
        var user = new UserContext(java.util.Set.of(), false, "", false, "user-1");
        when(requesterRights.userOf("user-1")).thenReturn(java.util.Optional.of(user));
        when(requesterRights.accessible(java.util.List.of(accessible, other), user,
                org.eclipse.slm.common.access.AccessMode.EXECUTE)).thenReturn(java.util.List.of(accessible));
        when(requesterRights.userOf("deleted")).thenReturn(java.util.Optional.empty());
        when(requesterRights.userOf("unknown")).thenThrow(new IllegalStateException("connection refused"));
        var content = "{\"resourceIds\":[\"" + accessible + "\",\"" + other + "\"]}";
        java.util.function.BiFunction<String, String, org.springframework.test.web.servlet.RequestBuilder> request =
                (userId, role) -> post("/resources/access-checks/users/" + userId).with(csrf())
                        .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt()
                                .authorities(new org.springframework.security.core.authority.SimpleGrantedAuthority(role)))
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(content);

        mockMvc.perform(request.apply("user-1", "ROLE_slm-system")).andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
                        .json("[\"" + accessible + "\"]", org.springframework.test.json.JsonCompareMode.STRICT));
        mockMvc.perform(request.apply("deleted", "ROLE_slm-system")).andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().string("[]"));
        mockMvc.perform(request.apply("unknown", "ROLE_slm-system")).andExpect(status().isServiceUnavailable());
        mockMvc.perform(request.apply("user-1", "ROLE_slm-user")).andExpect(result ->
                Assertions.assertThat(result.getResponse().getStatus()).isEqualTo(403));
    }

    @Test
    @DisplayName("Application Context loads")
    public void contextLoads() {
        Assertions.assertThat(controller).isNotNull();
    }

    @Nested
    @DisplayName("Get existing resource (GET " + ResourcesRestApiConfig.BASE_PATH + "/{resourceId})")
    public  class getResource {

        @Test
        @DisplayName("Unauthenticated request")
        public void unauthenticatedRequest() throws Exception {
            var resourceId = UUID.randomUUID();
            var path = ResourcesRestApiConfig.BASE_PATH + "/" + resourceId;

            when(resourcesManager.getResourceById(eq(resourceId), any(UserContext.class), eq(org.eclipse.slm.common.access.AccessMode.READ)))
                    .thenReturn(java.util.Optional.empty());

            mockMvc.perform(
                            get(path))
                    .andExpect(status().isUnauthorized());
        }

        @Test
        @DisplayName("Resource doesn't exist")
        @WithJwt("default_user.json")
        public void noResources() throws Exception {
            var resourceId = UUID.randomUUID();
            var path = ResourcesRestApiConfig.BASE_PATH + "/" + resourceId;

            when(resourcesManager.getResourceById(eq(resourceId), any(UserContext.class), eq(org.eclipse.slm.common.access.AccessMode.READ)))
                    .thenReturn(java.util.Optional.empty());

            mockMvc.perform(
                            get(path))
                    .andExpect(status().isNotFound())
                    .andExpect(result -> assertTrue(result.getResolvedException() instanceof ResourceNotFoundException));
        }

        @Test
        @DisplayName("Resource exists")
        @WithJwt("default_user.json")
        public void resourceExists() throws Exception {
            var testResource = ResourcesRestControllerITHelper.getTestResource();
            when(resourcesManager.getResourceById(eq(testResource.getId()), any(UserContext.class), eq(org.eclipse.slm.common.access.AccessMode.READ)))
                    .thenReturn(java.util.Optional.of(testResource));

            var receivedResource = resourcesRestControllerITHelper.getResource(testResource.getId());

            assertEquals(testResource.getHostname(), receivedResource.getHostname());
            assertEquals(testResource.getIp(), receivedResource.getIp());
        }
    }

    @Nested
    @DisplayName("Get existing resources (GET " + ResourcesRestApiConfig.BASE_PATH + ")")
    public  class getExistingResources {

        @Test
        @DisplayName("Unauthenticated request")
        public void unauthenticatedRequest() throws Exception {
            var resourceId = UUID.randomUUID();
            var path = ResourcesRestApiConfig.BASE_PATH;

            when(resourcesManager.getResourceById(eq(resourceId), any(UserContext.class), eq(org.eclipse.slm.common.access.AccessMode.READ)))
                    .thenReturn(java.util.Optional.empty());

            mockMvc.perform(
                            get(path))
                    .andExpect(status().isUnauthorized());
        }

        @Test
        @DisplayName("No resources present")
        @WithJwt("default_user.json")
        public void noResources() throws Exception {
            var resources = resourcesRestControllerITHelper.getResources();

            assertEquals(resources.size(), 0);
        }

        @Test
        @DisplayName("Two resources present")
        @WithJwt("default_user.json")
        public void twoResourcesPresent() throws Exception {
            var testResource1 = ResourcesRestControllerITHelper.getTestResource();
            var testResource2 = ResourcesRestControllerITHelper.getTestResource();
            when(resourcesManager.getResources(any(UserContext.class), eq(org.eclipse.slm.common.access.AccessMode.READ)))
                    .thenReturn(List.of(testResource1, testResource2));

            var resources = resourcesRestControllerITHelper.getResources();
            assertEquals(2, resources.size());

            var optionalFictionalResource = resources.stream().filter(r -> r.getId().equals(testResource1.getId())).findAny();
            assertTrue(optionalFictionalResource.isPresent());
            var fictionalResource = optionalFictionalResource.get();
            assertEquals(testResource1.getHostname(), fictionalResource.getHostname());
            assertEquals(testResource1.getIp(), fictionalResource.getIp());

            var optionalExistingResource = resources.stream().filter(r -> r.getId().equals(testResource2.getId())).findAny();
            assertTrue(optionalExistingResource.isPresent());
            var existingResource = optionalExistingResource.get();
            assertEquals(testResource2.getHostname(), existingResource.getHostname());
            assertEquals(testResource2.getIp(), existingResource.getIp());
        }
    }

    @Nested
    @DisplayName("Add new resource (POST " + ResourcesRestApiConfig.BASE_PATH + "/{resourceId})")
    public  class addResource {

        @Test
        @DisplayName("Unauthenticated request")
        public void unauthenticatedRequest() throws Exception {
            var resourceId = UUID.randomUUID();
            var path = ResourcesRestApiConfig.BASE_PATH + "/" + resourceId;

            mockMvc.perform(
                            post(path)
                            .with(csrf()))
                    .andExpect(status().isUnauthorized());
        }

        @Test
        @DisplayName("Add new resource")
        @WithJwt("user_in_test_group.json")
        public void addNewResource() throws Exception {
            var testResource = ResourcesRestControllerITHelper.getTestResource();
            var path = ResourcesRestApiConfig.BASE_PATH;
            var resourceCreateRequest = new CreateResourceRequest(
                    testResource.getHostname(),
                    testResource.getIp(),
                    null,
                    "/test/group"
            );
            var objectMapper = JsonMapper.builder().build();
            var jsonBody = objectMapper.writeValueAsString(resourceCreateRequest);

            mockMvc.perform(
                            post(path)
                                    .with(csrf())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(jsonBody))
                    .andExpect(status().isCreated())
                    .andReturn().getResponse();
        }

        @Test
        @DisplayName("Add new resource with invalid definition")
        @WithJwt("user_in_test_group.json")
        public void addNewResourceWithInvalidDefinition() throws Exception {
            var testResource = ResourcesRestControllerITHelper.getTestResource();
            var path = ResourcesRestApiConfig.BASE_PATH;
            var jsonBody = new ObjectMapper().writeValueAsString(new CreateResourceRequest(
                    testResource.getHostname(),
                    testResource.getIp(),
                    null,
                    "/test/group"
            ));
            when(resourcesManager.createResource(any(), any(), any(), any(), any(), any(), any(), any()))
                    .thenThrow(new ResourceDefinitionException("Digital nameplate (digitalNameplateV3) of resource cannot be null"));

            mockMvc.perform(
                            post(path)
                                    .with(csrf())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(jsonBody))
                    .andExpect(status().isBadRequest())
                    .andExpect(result -> assertTrue(result.getResolvedException() instanceof ResourceDefinitionException));
        }
    }


    @Nested
    @DisplayName("Add or update existing resource (PUT " + ResourcesRestApiConfig.BASE_PATH + "/{resourceId})")
    public  class addOrUpdateExistingResource {

        @Test
        @DisplayName("Unauthenticated request")
        public void unauthenticatedRequest() throws Exception {
            var resourceId = UUID.randomUUID();
            var path = ResourcesRestApiConfig.BASE_PATH + "/" + resourceId;

            mockMvc.perform(
                            put(path)
                            .with(csrf()))
                    .andExpect(status().isUnauthorized());
        }

        @Test
        @DisplayName("Add existing resource for a group the user is not a member of")
        @WithJwt("default_user.json")
        public void addExistingResourceForForeignGroup() throws Exception {
            var testResource = ResourcesRestControllerITHelper.getTestResource();
            var path = ResourcesRestApiConfig.BASE_PATH + "/" + testResource.getId();
            var resourceCreateRequest = new CreateResourceRequest(
                    testResource.getHostname(),
                    testResource.getIp(),
                    null,
                    "/test/group"
            );
            var jsonBody = JsonMapper.builder().build().writeValueAsString(resourceCreateRequest);

            mockMvc.perform(
                            put(path).with(csrf())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(jsonBody))
                    .andExpect(status().isForbidden());
            verifyNoInteractions(resourcesManager);
        }

        @Test
        @DisplayName("Add existing resource")
        @WithJwt("user_in_test_group.json")
        public void addExistingResource() throws Exception {
            var testResource = ResourcesRestControllerITHelper.getTestResource();
            var path = ResourcesRestApiConfig.BASE_PATH + "/" + testResource.getId();
            var resourceCreateRequest = new CreateResourceRequest(
                    testResource.getHostname(),
                    testResource.getIp(),
                    null,
                    "/test/group"
            );
            var objectMapper = JsonMapper.builder().build();
            var jsonBody = objectMapper.writeValueAsString(resourceCreateRequest);

            mockMvc.perform(
                            put(path).with(csrf())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(jsonBody))
                    .andExpect(status().isCreated())
                    .andReturn().getResponse();
        }
    }


    @Nested
    @DisplayName("Delete resources (DELETE /resources/)")
    public  class deleteResource {

        @Test
        @DisplayName("Unauthenticated request")
        public void unauthenticatedRequest() throws Exception {
            var resourceId = UUID.randomUUID();
            var path = ResourcesRestApiConfig.BASE_PATH + "/" + resourceId;

            mockMvc.perform(
                            delete(path)
                                    .with(csrf()))
                    .andExpect(status().isUnauthorized());
        }

        @Test
        @DisplayName("Resource doesn't exist")
        @WithJwt("default_user.json")
        public void noResources() throws Exception {
            var resourceId = UUID.randomUUID();
            var path = ResourcesRestApiConfig.BASE_PATH + "/" + resourceId;
            doThrow(new ResourceNotFoundException(resourceId))
                    .when(resourcesManager).deleteResource(eq(resourceId), any(UserContext.class));

            mockMvc.perform(
                            delete(path).with(csrf()))
                    .andExpect(status().isNotFound())
                    .andExpect(result -> assertTrue(result.getResolvedException() instanceof ResourceNotFoundException));
        }

        @Test
        @DisplayName("Resource exists")
        @WithJwt("default_user.json")
        public void resourceExists() throws Exception {
            var testResource = ResourcesRestControllerITHelper.getTestResource();
            when(resourcesManager.getResources(any(UserContext.class), eq(org.eclipse.slm.common.access.AccessMode.READ)))
                    .thenReturn(List.of(testResource));

            var path = ResourcesRestApiConfig.BASE_PATH + "/" + testResource.getId();
            mockMvc.perform(
                        delete(path).with(csrf()))
                    .andExpect(status().isOk());

            verify(resourcesManager).deleteResource(
                    eq(testResource.getId()),
                    any(UserContext.class)
            );
        }
    }
}
