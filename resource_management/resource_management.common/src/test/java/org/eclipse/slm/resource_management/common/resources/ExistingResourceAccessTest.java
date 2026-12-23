package org.eclipse.slm.resource_management.common.resources;

import org.eclipse.slm.common.access.*;
import org.eclipse.slm.resource_management.common.access.AccessControlObjectType;
import org.eclipse.slm.resource_management.common.aas.ResourcesAasHandler;
import org.eclipse.slm.resource_management.common.aas.submodels.digitalnameplate.DigitalNameplateV3;
import org.eclipse.slm.resource_management.common.adapters.ResourcesVaultClient;
import org.eclipse.slm.resource_management.common.exceptions.ResourceNotFoundException;
import org.eclipse.slm.resource_management.common.location.LocationJpaRepository;
import org.eclipse.slm.resource_management.common.remote_access.RemoteAccessManager;
import org.eclipse.slm.resource_management.common.resources.search.ResourceSearchDataRepository;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;

import org.springframework.web.server.ResponseStatusException;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@DataJpaTest
@org.springframework.test.context.ContextConfiguration(classes = ExistingResourceAccessTest.Config.class)
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class ExistingResourceAccessTest {
    @org.springframework.context.annotation.Configuration @org.springframework.boot.autoconfigure.EnableAutoConfiguration
    @org.springframework.boot.persistence.autoconfigure.EntityScan({"org.eclipse.slm.common.access","org.eclipse.slm.resource_management.common"})
    @org.springframework.data.jpa.repository.config.EnableJpaRepositories(basePackageClasses = {AccessControlPolicyRepository.class, ResourceJpaRepository.class})
    static class Config {}
    @Autowired AccessControlPolicyRepository policies;
    @Autowired ResourceJpaRepository resources;
    static final String OWNER = "/users/owner", OTHER = "/users/other";
    ResourcesVaultClient vault = mock(ResourcesVaultClient.class);
    AccessControlService access;
    ResourcesRestController controller;

    @BeforeEach void setUp() {
        when(vault.ownerGroupHasVaultGroup(any())).thenReturn(true);
        when(vault.createVaultPath(any(), any())).thenAnswer(i -> "resources/" + i.getArgument(0));
        access = new AccessControlService(policies);
        var manager = new ResourcesManagerImpl(resources, access, vault, Optional.empty(),
                mock(LocationJpaRepository.class), mock(ApplicationEventPublisher.class), mock(ResourcesAasHandler.class),
                mock(ResourceEventMessageSender.class), mock(RemoteAccessManager.class), mock(ResourceSearchDataRepository.class));
        controller = new ResourcesRestController(manager, null, null);
    }
    @AfterEach void clear() { SecurityContextHolder.clearContext(); }

    void login(String group) {
        var jwt = Jwt.withTokenValue("t").header("alg", "none").subject("s").claim("groups", List.of(group))
                .claim("realm_access", Map.of("roles", List.of("slm-user"))).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
    }
    CreateResourceRequest request(String host, String ip, String group) {
        var r = mock(CreateResourceRequest.class);
        when(r.getResourceHostname()).thenReturn(host);
        when(r.getResourceIp()).thenReturn(ip);
        when(r.getDigitalNameplateV3()).thenReturn(new DigitalNameplateV3());
        when(r.getFullPathOwnerGroupId()).thenReturn(group);
        return r;
    }

    @Test
    void anExistingResourceCannotBeCreatedAgain() throws Exception {
        var id = UUID.randomUUID();
        login(OWNER);
        controller.addExistingResourceWithId(id, request("owner-host", "10.0.0.1", OWNER));
        login(OTHER);
        var request = request("other-host", "192.0.2.66", OTHER);

        var exception = assertThrows(ResponseStatusException.class, () -> controller.addExistingResourceWithId(id, request));

        assertEquals(409, exception.getStatusCode().value());
        assertFalse(access.hasAccess(AccessControlObjectType.RESOURCE, id, new UserContext(Set.of(OTHER), false)));
        assertEquals("10.0.0.1", resources.findById(id).orElseThrow().getIp());
        verify(vault, never()).createVaultPath(id, OTHER);
    }

    @Test
    void connectionParametersAndOwnerGroupsNeedAccessToTheResource() throws Exception {
        var id = UUID.randomUUID();
        login(OWNER);
        controller.addExistingResourceWithId(id, request("owner-host", "10.0.0.1", OWNER));
        controller.setConnectionParametersOfResource(id, "parameters");
        verify(vault).addSecretsForResource(eq("resources/" + id), eq("ConnectionParameters"), any());
        assertEquals(Set.of(OWNER), controller.getOwnerGroupsOfResource(id).getBody());

        login(OTHER);
        assertThrows(ResourceNotFoundException.class, () -> controller.setConnectionParametersOfResource(id, "other"));
        assertThrows(ResourceNotFoundException.class, () -> controller.getOwnerGroupsOfResource(id));
        verify(vault, times(1)).addSecretsForResource(any(), any(), any());

        var serviceToken = Jwt.withTokenValue("t").header("alg", "none").subject("s").claim("client_id", "notification-service")
                .claim("groups", List.of("/backendServices/notification-service")).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(serviceToken, List.of()));
        assertEquals(Set.of(OWNER), controller.getOwnerGroupsOfResource(id).getBody());
        assertThrows(ResourceNotFoundException.class, () -> controller.setConnectionParametersOfResource(id, "other"));
    }
}
