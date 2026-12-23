package org.eclipse.slm.resource_management.features.importer;

import org.eclipse.slm.platform_management.service.client.PlatformManagementClientFactory;
import org.eclipse.slm.resource_management.common.aas.ResourcesSubmodelManager;
import org.eclipse.slm.resource_management.common.location.Location;
import org.eclipse.slm.resource_management.common.location.LocationHandler;
import org.eclipse.slm.resource_management.common.remote_access.RemoteAccessManager;
import org.eclipse.slm.resource_management.common.resources.ResourcesManager;
import org.eclipse.slm.resource_management.features.device_capabilities.jobs.CapabilityJobService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** An import must not be a way around the rule that only administrators manage locations. */
class ImporterServiceLocationsTest {

    private static final UUID EXISTING = UUID.randomUUID();

    private final ResourcesManager resourcesManager = mock(ResourcesManager.class, RETURNS_DEEP_STUBS);

    private final LocationHandler locationHandler = mock(LocationHandler.class);

    private final ImporterService importerService = new ImporterService(this.resourcesManager,
            mock(CapabilityJobService.class), this.locationHandler, mock(ResourcesSubmodelManager.class),
            mock(RemoteAccessManager.class), mock(PlatformManagementClientFactory.class));

    @BeforeEach
    void setUp() {
        when(this.locationHandler.getLocations()).thenReturn(List.of(new Location(EXISTING, "Hall 1")));
    }

    @Test
    void userCannotAddOrRenameLocationsAndNothingIsImported() {
        for (var locations : List.of(Map.of(UUID.randomUUID(), "Hall 2"), Map.of(EXISTING, "Hall 2"))) {
            assertThatThrownBy(() -> this.importWith("slm-user", locations))
                    .isInstanceOfSatisfying(ResponseStatusException.class,
                            e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN))
                    .hasMessageContaining("Hall 2");
        }

        verify(this.locationHandler, never()).addLocation(any());
        verifyNoInteractions(this.resourcesManager);
    }

    @Test
    void userImportsDevicesAtExistingLocations() throws Exception {
        this.importWith("slm-user", Map.of(EXISTING, "Hall 1"));

        verify(this.locationHandler, never()).addLocation(any());
        verify(this.resourcesManager).setLocationOfResource(any(), eq(EXISTING), any());
    }

    @Test
    void administratorAddsLocations() {
        this.importWith("slm-admin", Map.of(EXISTING, "Hall 1", UUID.randomUUID(), "Hall 2"));

        verify(this.locationHandler).addLocation(argThat(location -> location.getName().equals("Hall 2")));
    }

    private void importWith(String role, Map<UUID, String> locations) {
        var jwt = Jwt.withTokenValue("token").header("alg", "none").subject(UUID.randomUUID().toString())
                .claim("groups", List.of()).build();
        var importDefinition = new ImportDefinition();
        importDefinition.setLocations(locations);
        importDefinition.setDevices(List.of(new ImportDevice.Builder().resourceId(UUID.randomUUID()).hostname("device")
                .locationId(EXISTING).build()));
        this.importerService.importDevices(new JwtAuthenticationToken(jwt,
                AuthorityUtils.createAuthorityList("ROLE_" + role)), importDefinition, "/users/x");
    }
}
