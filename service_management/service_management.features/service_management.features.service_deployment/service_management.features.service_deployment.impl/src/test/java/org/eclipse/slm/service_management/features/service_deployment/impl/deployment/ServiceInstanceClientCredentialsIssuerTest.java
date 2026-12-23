package org.eclipse.slm.service_management.features.service_deployment.impl.deployment;

import jakarta.ws.rs.core.Response;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOption;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionCategory;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionType;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionValue;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionValueType;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersion;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.keycloak.admin.client.resource.ClientResource;
import org.keycloak.admin.client.resource.ClientsResource;
import org.keycloak.admin.client.resource.RealmResource;
import org.keycloak.admin.client.resource.RoleMappingResource;
import org.keycloak.admin.client.resource.RoleScopeResource;
import org.keycloak.admin.client.resource.UserResource;
import org.keycloak.admin.client.resource.UsersResource;
import org.keycloak.representations.idm.ClientRepresentation;
import org.keycloak.representations.idm.CredentialRepresentation;
import org.keycloak.representations.idm.RealmRepresentation;
import org.keycloak.representations.idm.RoleRepresentation;
import org.keycloak.representations.idm.UserRepresentation;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ServiceInstanceClientCredentialsIssuerTest {

    private static final String INTERNAL_ID = "internal-id";
    private static final String SERVICE_ACCOUNT_USER_ID = "sa-user-id";
    private static final String DEFAULT_ROLE = "default-roles-fabos";

    private RealmResource realm;
    private ClientsResource clients;
    private ClientResource client;
    private RoleScopeResource realmRoles;
    private ServiceInstanceClientCredentialsIssuer issuer;
    private UUID serviceInstanceId;
    private String clientId;

    @BeforeEach
    void setUp() {
        realm = mock(RealmResource.class);
        clients = mock(ClientsResource.class);
        client = mock(ClientResource.class);
        when(realm.clients()).thenReturn(clients);
        when(clients.get(INTERNAL_ID)).thenReturn(client);

        var realmRepresentation = new RealmRepresentation();
        realmRepresentation.setDefaultRole(role(DEFAULT_ROLE));
        when(realm.toRepresentation()).thenReturn(realmRepresentation);
        var serviceAccountUser = new UserRepresentation();
        serviceAccountUser.setId(SERVICE_ACCOUNT_USER_ID);
        when(client.getServiceAccountUser()).thenReturn(serviceAccountUser);
        var users = mock(UsersResource.class);
        var user = mock(UserResource.class);
        var roleMappings = mock(RoleMappingResource.class);
        realmRoles = mock(RoleScopeResource.class);
        when(realm.users()).thenReturn(users);
        when(users.get(SERVICE_ACCOUNT_USER_ID)).thenReturn(user);
        when(user.roles()).thenReturn(roleMappings);
        when(roleMappings.realmLevel()).thenReturn(realmRoles);
        when(realmRoles.listAll()).thenReturn(List.of(role(DEFAULT_ROLE), role("offline_access")));

        issuer = new ServiceInstanceClientCredentialsIssuer(() -> realm, () -> "https://slm/keycloak/realms/fabos/protocol/openid-connect/token");
        serviceInstanceId = UUID.randomUUID();
        clientId = "slm-service-" + serviceInstanceId;
    }

    private static RoleRepresentation role(String name) {
        var role = new RoleRepresentation();
        role.setName(name);
        return role;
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
    void createsReadOnlyClientWithBasyxAudienceIfMissing() {
        when(clients.findByClientId(clientId)).thenReturn(List.of(), List.of(existing()));
        when(clients.create(any())).thenReturn(Response.status(201).build());
        when(client.getSecret()).thenReturn(secret("generated"));

        assertThat(issuer.issueSecret(serviceInstanceId)).isEqualTo("generated");

        var created = ArgumentCaptor.forClass(ClientRepresentation.class);
        verify(clients).create(created.capture());
        var representation = created.getValue();
        assertThat(representation.getClientId()).isEqualTo(clientId);
        assertThat(representation.isPublicClient()).isFalse();
        assertThat(representation.isServiceAccountsEnabled()).isTrue();
        assertThat(representation.isStandardFlowEnabled()).isFalse();
        assertThat(representation.isDirectAccessGrantsEnabled()).isFalse();
        assertThat(representation.getProtocolMappers()).singleElement()
                .satisfies(mapper -> assertThat(mapper.getConfig()).containsEntry("included.client.audience", "basyx"));
        // the default role (contains basyx-write) is removed from the service account, nothing else
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<RoleRepresentation>> removed = ArgumentCaptor.forClass(List.class);
        verify(realmRoles).remove(removed.capture());
        assertThat(removed.getValue()).extracting(RoleRepresentation::getName).containsExactly(DEFAULT_ROLE);
    }

    @Test
    void regeneratesSecretOfExistingClient() {
        when(clients.findByClientId(clientId)).thenReturn(List.of(existing()));
        when(client.generateNewSecret()).thenReturn(secret("regenerated"));

        assertThat(issuer.issueSecret(serviceInstanceId)).isEqualTo("regenerated");
        verify(clients, never()).create(any());
    }

    @Test
    void failsIfKeycloakRejectsTheClient() {
        when(clients.findByClientId(clientId)).thenReturn(List.of());
        when(clients.create(any())).thenReturn(Response.status(403).build());

        assertThatThrownBy(() -> issuer.issueSecret(serviceInstanceId)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void deleteIsBestEffort() {
        when(clients.findByClientId(clientId)).thenThrow(new IllegalStateException("Keycloak down"));

        issuer.deleteClient(serviceInstanceId);
    }

    @Test
    void deletesExistingClient() {
        when(clients.findByClientId(clientId)).thenReturn(List.of(existing()));

        issuer.deleteClient(serviceInstanceId);

        verify(client).remove();
    }

    private static ServiceOfferingVersion versionWithOptions(ServiceOption... options) {
        var version = new ServiceOfferingVersion();
        version.setServiceOptionCategories(List.of(new ServiceOptionCategory(0L, "Environment", List.of(options))));
        return version;
    }

    private static ServiceOption option(String key, ServiceOptionValueType valueType, String defaultValue) {
        return new ServiceOption("app", key, key, "", ServiceOptionType.ENVIRONMENT_VARIABLE, defaultValue, valueType,
                false, false);
    }

    @Test
    void appliesTheSecretOnlyInsideTheScopeAndOnlyForTheDeploymentVariable() throws Exception {
        when(clients.findByClientId(clientId)).thenReturn(List.of(existing()));
        when(client.generateNewSecret()).thenReturn(secret("s3cr3t"));
        var version = versionWithOptions(
                option("CLIENT_SECRET", ServiceOptionValueType.DEPLOYMENT_VARIABLE, "AAS_CLIENT_SECRET"),
                // a STRING option whose value happens to be the variable name is left alone
                option("OTHER", ServiceOptionValueType.STRING, "AAS_CLIENT_SECRET"));
        var values = new ArrayList<>(List.of(
                new ServiceOptionValue("app|CLIENT_SECRET", "AAS_CLIENT_SECRET"),
                new ServiceOptionValue("app|OTHER", "AAS_CLIENT_SECRET")));

        try (var ignored = issuer.applyClientSecret(version, values, serviceInstanceId)) {
            assertThat(values).extracting(ServiceOptionValue::getValue).containsExactly("s3cr3t", "AAS_CLIENT_SECRET");
        }

        assertThat(values).extracting(ServiceOptionValue::getValue).containsExactly("AAS_CLIENT_SECRET", "AAS_CLIENT_SECRET");
    }

    @Test
    void touchesNoKeycloakWithoutTheVariable() throws Exception {
        var noKeycloak = new ServiceInstanceClientCredentialsIssuer(
                () -> { throw new AssertionError("no Keycloak access expected"); }, () -> "unused");
        var version = versionWithOptions(option("PORT", ServiceOptionValueType.INTEGER, "80"));
        var values = List.of(new ServiceOptionValue("app|PORT", "80"));

        try (var ignored = noKeycloak.applyClientSecret(version, values, serviceInstanceId)) {
            assertThat(values.get(0).getValue()).isEqualTo("80");
        }
    }

    @Test
    void restoresThePlaceholderIfGenerationFails() {
        when(clients.findByClientId(clientId)).thenReturn(List.of(existing()));
        when(client.generateNewSecret()).thenReturn(secret("s3cr3t"));
        var version = versionWithOptions(
                option("CLIENT_SECRET", ServiceOptionValueType.DEPLOYMENT_VARIABLE, "AAS_CLIENT_SECRET"));
        var values = List.of(new ServiceOptionValue("app|CLIENT_SECRET", "AAS_CLIENT_SECRET"));

        assertThatThrownBy(() -> {
            try (var ignored = issuer.applyClientSecret(version, values, serviceInstanceId)) {
                throw new IllegalArgumentException("broken compose file");
            }
        }).isInstanceOf(IllegalArgumentException.class);
        assertThat(values.get(0).getValue()).isEqualTo("AAS_CLIENT_SECRET");
    }
}
