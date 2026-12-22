package org.eclipse.slm.resource_management.features.device_capabilities.jobs;

import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.ProcessingException;
import jakarta.ws.rs.core.Response;
import org.eclipse.slm.resource_management.common.resources.ResourceDTO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.keycloak.admin.client.resource.ClientResource;
import org.keycloak.admin.client.resource.ClientsResource;
import org.keycloak.admin.client.resource.RealmResource;
import org.keycloak.admin.client.resource.RoleScopeResource;
import org.keycloak.representations.idm.ClientRepresentation;
import org.keycloak.representations.idm.CredentialRepresentation;
import org.keycloak.representations.idm.RoleRepresentation;
import org.keycloak.representations.idm.UserRepresentation;
import org.mockito.Answers;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ResourceClientCredentialsIssuerTest {

    private static final String INTERNAL_ID = "internal-id";
    private static final RoleRepresentation BASYX_WRITE = new RoleRepresentation("basyx-write", null, false);

    private RealmResource realm;
    private RoleScopeResource serviceAccountRoles;
    private ClientsResource clients;
    private ClientResource client;
    private ResourceClientCredentialsIssuer issuer;
    private UUID resourceId;
    private String clientId;

    @BeforeEach
    void setUp() {
        realm = mock(RealmResource.class, Answers.RETURNS_DEEP_STUBS);
        clients = mock(ClientsResource.class);
        client = mock(ClientResource.class);
        when(realm.clients()).thenReturn(clients);
        when(clients.get(INTERNAL_ID)).thenReturn(client);
        var serviceAccount = new UserRepresentation();
        serviceAccount.setId("service-account-id");
        when(client.getServiceAccountUser()).thenReturn(serviceAccount);
        serviceAccountRoles = mock(RoleScopeResource.class);
        when(realm.users().get("service-account-id").roles().realmLevel()).thenReturn(serviceAccountRoles);
        when(realm.roles().get("basyx-write").toRepresentation()).thenReturn(BASYX_WRITE);
        issuer = new ResourceClientCredentialsIssuer(() -> realm);
        resourceId = UUID.randomUUID();
        clientId = "slm-resource-" + resourceId;
    }

    private static ClientRepresentation existing() {
        var representation = new ClientRepresentation();
        representation.setId(INTERNAL_ID);
        return representation;
    }

    private static CredentialRepresentation secret(String value) {
        var credential = new CredentialRepresentation();
        credential.setValue(value);
        return credential;
    }

    @Test
    void createsConfidentialServiceAccountClientWithBasyxAudienceIfMissing() {
        when(clients.findByClientId(clientId)).thenReturn(List.of(), List.of(existing()));
        when(clients.create(any())).thenReturn(Response.status(201).build());
        when(client.getSecret()).thenReturn(secret("generated"));

        var vars = issuer.issueSecretVars(resourceId);

        assertThat(vars).containsOnly(
                java.util.Map.entry("resource_client_id", clientId),
                java.util.Map.entry("resource_client_secret", "generated"));
        var created = ArgumentCaptor.forClass(ClientRepresentation.class);
        verify(clients).create(created.capture());
        var representation = created.getValue();
        assertThat(representation.getClientId()).isEqualTo(clientId);
        assertThat(representation.isPublicClient()).isFalse();
        assertThat(representation.isServiceAccountsEnabled()).isTrue();
        assertThat(representation.isStandardFlowEnabled()).isFalse();
        assertThat(representation.isDirectAccessGrantsEnabled()).isFalse();
        assertThat(representation.isImplicitFlowEnabled()).isFalse();
        assertThat(representation.getProtocolMappers()).singleElement().satisfies(mapper -> {
            assertThat(mapper.getName()).isEqualTo("basyx-audience");
            assertThat(mapper.getProtocol()).isEqualTo("openid-connect");
            assertThat(mapper.getProtocolMapper()).isEqualTo("oidc-audience-mapper");
            assertThat(mapper.getConfig())
                    .containsEntry("included.client.audience", "basyx")
                    .containsEntry("access.token.claim", "true")
                    .containsEntry("id.token.claim", "false");
        });
        verify(client, never()).generateNewSecret();
        verify(serviceAccountRoles).add(List.of(BASYX_WRITE));
    }

    @Test
    void regeneratesTheSecretOfAnExistingClient() {
        when(clients.findByClientId(clientId)).thenReturn(List.of(existing()));
        when(client.generateNewSecret()).thenReturn(secret("regenerated"));

        var vars = issuer.issueSecretVars(resourceId);

        assertThat(vars).containsEntry("resource_client_id", clientId)
                .containsEntry("resource_client_secret", "regenerated");
        verify(clients, never()).create(any());
        verify(serviceAccountRoles).add(List.of(BASYX_WRITE));
    }

    @Test
    void takesOverAClientCreatedConcurrently() {
        when(clients.findByClientId(clientId)).thenReturn(List.of(), List.of(existing()));
        when(clients.create(any())).thenReturn(Response.status(409).build());
        when(client.generateNewSecret()).thenReturn(secret("regenerated"));

        assertThat(issuer.issueSecretVars(resourceId)).containsEntry("resource_client_secret", "regenerated");
    }

    @Test
    void failsIfKeycloakRejectsTheClient() {
        when(clients.findByClientId(clientId)).thenReturn(List.of());
        when(clients.create(any())).thenReturn(Response.status(403).build());

        assertThatThrownBy(() -> issuer.issueSecretVars(resourceId))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("403");
    }

    @Test
    void failsIfKeycloakReturnsNoSecret() {
        when(clients.findByClientId(clientId)).thenReturn(List.of(existing()));
        when(client.generateNewSecret()).thenReturn(secret(null));

        assertThatThrownBy(() -> issuer.issueSecretVars(resourceId)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void deletesTheClientOfTheResource() {
        when(clients.findByClientId(clientId)).thenReturn(List.of(existing()));

        issuer.deleteClient(resourceId);

        verify(client).remove();
    }

    @Test
    void deletingAMissingClientIsFine() {
        when(clients.findByClientId(clientId)).thenReturn(List.of());

        issuer.deleteClient(resourceId);

        verify(client, never()).remove();
    }

    @Test
    void deletingIsBestEffort() {
        when(clients.findByClientId(clientId)).thenReturn(List.of(existing()));
        org.mockito.Mockito.doThrow(new NotFoundException()).when(client).remove();
        issuer.deleteClient(resourceId);

        when(clients.findByClientId(clientId)).thenThrow(new ProcessingException("connection refused"));
        issuer.deleteClient(resourceId);
    }

    @Test
    void deletesTheClientWhenTheResourceIsDeleted() {
        when(clients.findByClientId(clientId)).thenReturn(List.of(existing()));
        var resource = new ResourceDTO(resourceId, null, null, null, null, null, false, List.of(), List.of(), null);

        issuer.onResourceDeleted(resource);

        verify(client).remove();
    }
}
