package org.eclipse.slm.service_management.features.service_offerings.impl.servicevendors;

import org.eclipse.slm.common.keycloak.config.KeycloakAdminClient;
import org.eclipse.slm.service_management.common.impl.AbstractRestControllerIT;
import org.eclipse.slm.service_management.features.service_offerings.api.servicecategories.ServiceOfferingCategory;
import org.eclipse.slm.service_management.features.service_offerings.api.servicerepositories.ServiceRepository;
import org.eclipse.slm.service_management.features.service_offerings.api.servicerepositories.ServiceRepositoryType;
import org.eclipse.slm.service_management.features.service_offerings.impl.servicecategories.ServiceOfferingCategoryHandler;
import org.eclipse.slm.service_management.features.service_offerings.impl.servicecategories.ServiceOfferingOfferingCategoriesRestController;
import org.eclipse.slm.service_management.features.service_offerings.impl.servicerepositories.ServiceRepositoriesRestController;
import org.eclipse.slm.service_management.features.service_offerings.impl.servicerepositories.ServiceRepositoryHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest({ServiceRepositoriesRestController.class, ServiceOfferingOfferingCategoriesRestController.class})
@ContextConfiguration(classes = {ServiceRepositoriesRestController.class, ServiceOfferingOfferingCategoriesRestController.class,
        ServiceVendorGuard.class, ServiceVendorRepository.class, RepositoryAndCategoryPermissionsTest.MethodSecurity.class})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DisplayName("REST API | Who may manage service repositories and categories")
class RepositoryAndCategoryPermissionsTest extends AbstractRestControllerIT {

    @EnableMethodSecurity(proxyTargetClass = true)
    static class MethodSecurity {
    }

    private static final UUID VENDOR = UUID.randomUUID();
    private static final UUID OTHER_VENDOR = UUID.randomUUID();
    private static final UUID REPOSITORY = UUID.randomUUID();
    private static final String REPOSITORIES = "/services/vendors/" + VENDOR + "/repositories";
    private static final String CATEGORIES = "/services/offerings/categories";
    private static final String BODY = """
            {"id": "%s", "serviceVendorId": "%s", "address": "registry.example.com", "username": "u", "password": "secret",
             "type": "DOCKER_REGISTRY"}""".formatted(UUID.randomUUID(), OTHER_VENDOR);

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ServiceRepositoryHandler repositoryHandler;

    @MockitoBean
    private ServiceOfferingCategoryHandler categoryHandler;

    @MockitoBean
    private ServiceVendorJpaRepository serviceVendorJpaRepository;

    @MockitoBean
    private KeycloakAdminClient keycloakAdminClient;

    @BeforeEach
    void stored() throws Exception {
        var repository = new ServiceRepository(REPOSITORY);
        repository.setServiceVendorId(VENDOR);
        repository.setAddress("registry.example.com");
        repository.setPassword("secret");
        repository.setServiceRepositoryType(ServiceRepositoryType.DOCKER_REGISTRY);
        when(repositoryHandler.getRepositoriesOfServiceVendor(VENDOR)).thenReturn(List.of(repository));
        when(repositoryHandler.createOrUpdateServiceRepository(any())).thenAnswer(call -> call.getArgument(0));
        when(categoryHandler.createServiceCategory(any())).thenReturn(new ServiceOfferingCategory("Demo"));
        when(categoryHandler.createOrUpdateServiceCategory(any())).thenReturn(new ServiceOfferingCategory("Demo"));
        when(categoryHandler.getServiceCategoryById(1)).thenReturn(new ServiceOfferingCategory("Demo"));
    }

    @ParameterizedTest(name = "{0} {1}: admin {2}, developer {3}, developer of another vendor {4}, user {5}, API key {6}")
    @CsvSource({
            "GET,    '',            200, 200, 403, 403, 403",
            "POST,   '',            200, 200, 403, 403, 403",
            "PUT,    /{repository}, 200, 200, 403, 403, 200",
            "DELETE, /{repository}, 200, 200, 403, 403, 403",
    })
    void repositories(String method, String path, int admin, int developer, int otherDeveloper, int user, int apiKey) throws Exception {
        var url = REPOSITORIES + path.replace("{repository}", REPOSITORY.toString());
        expect(method, url, BODY, admin, developer, otherDeveloper, user, apiKey);
    }

    @ParameterizedTest(name = "{0} {1}: admin {2}, developer {3}, developer of another vendor {4}, user {5}, API key {6}")
    @CsvSource({
            "GET,    '', 200, 200, 200, 200, 200",
            "GET,    /1, 200, 200, 200, 200, 200",
            "POST,   '', 200, 403, 403, 403, 403",
            "PUT,    '', 200, 403, 403, 403, 200",
            "DELETE, /1, 200, 403, 403, 403, 403",
    })
    void categories(String method, String path, int admin, int developer, int otherDeveloper, int user, int apiKey) throws Exception {
        expect(method, CATEGORIES + path, "{\"id\": 1, \"name\": \"Demo\"}", admin, developer, otherDeveloper, user, apiKey);
    }

    @Test
    void vendorOfThePathCountsNotTheOneOfTheBody() throws Exception {
        send("PUT", REPOSITORIES + "/" + REPOSITORY, BODY, developerOf(VENDOR), 200);
        send("DELETE", REPOSITORIES + "/" + REPOSITORY, null, developerOf(VENDOR), 200);

        var saved = ArgumentCaptor.forClass(ServiceRepository.class);
        verify(repositoryHandler).createOrUpdateServiceRepository(saved.capture());
        assertThat(saved.getValue().getServiceVendorId()).isEqualTo(VENDOR);
        assertThat(saved.getValue().getId()).isEqualTo(REPOSITORY);
        verify(repositoryHandler).deleteServiceRepository(VENDOR, REPOSITORY);
    }

    @Test
    void passwordIsNotReturned() throws Exception {
        var body = send("GET", REPOSITORIES, null, developerOf(VENDOR), 200);

        assertThat(body).contains("registry.example.com").doesNotContain("secret").doesNotContain("password");
    }

    private void expect(String method, String url, String body, int admin, int developer, int otherDeveloper, int user, int apiKey)
            throws Exception {
        send(method, url, body, caller(List.of(), "slm-user", "slm-admin"), admin);
        send(method, url, body, developerOf(VENDOR), developer);
        send(method, url, body, developerOf(OTHER_VENDOR), otherDeveloper);
        send(method, url, body, caller(List.of("/userGroups/team-a"), "slm-user"), user);
        send(method, url, body, authentication(new UsernamePasswordAuthenticationToken("apiKeyUser", null,
                List.of(new SimpleGrantedAuthority("API_KEY")))), apiKey);
    }

    private String send(String method, String url, String body, RequestPostProcessor caller, int expected) throws Exception {
        var request = request(HttpMethod.valueOf(method), url).with(caller).with(csrf());
        if (body != null && !"GET".equals(method)) {
            request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return mockMvc.perform(request).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString();
    }

    private static RequestPostProcessor developerOf(UUID vendorId) {
        return caller(List.of("/vendor_" + vendorId), "slm-user");
    }

    private static RequestPostProcessor caller(List<String> groups, String... roles) {
        return jwt().jwt(token -> token.claim("groups", new ArrayList<>(groups)))
                .authorities(java.util.Arrays.stream(roles).map(role -> new SimpleGrantedAuthority("ROLE_" + role)).toArray(SimpleGrantedAuthority[]::new));
    }
}
