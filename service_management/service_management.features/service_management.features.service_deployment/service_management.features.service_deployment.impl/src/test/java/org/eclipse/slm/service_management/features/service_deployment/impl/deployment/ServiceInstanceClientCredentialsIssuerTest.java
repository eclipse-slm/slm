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
import org.keycloak.admin.client.resource.ProtocolMappersResource;
import org.keycloak.admin.client.resource.RealmResource;
import org.keycloak.admin.client.resource.RoleResource;
import org.keycloak.admin.client.resource.RolesResource;
import org.keycloak.admin.client.resource.RoleMappingResource;
import org.keycloak.admin.client.resource.RoleScopeResource;
import org.keycloak.admin.client.resource.UserResource;
import org.keycloak.admin.client.resource.UsersResource;
import org.keycloak.representations.idm.ClientRepresentation;
import org.keycloak.representations.idm.CredentialRepresentation;
import org.keycloak.representations.idm.ProtocolMapperRepresentation;
import org.keycloak.representations.idm.RealmRepresentation;
import org.keycloak.representations.idm.RoleRepresentation;
import org.keycloak.representations.idm.UserRepresentation;
import org.mockito.ArgumentCaptor;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ServiceInstanceClientCredentialsIssuerTest {

    private static final String INTERNAL_ID = "internal-id";
    private static final String SERVICE_ACCOUNT_USER_ID = "sa-user-id";
    private static final String DEFAULT_ROLE = "default-roles-fabos";
    private static final String DEVICE_ROLE = "slm-device";
    private static final String SM_CLIENT_ID = "service_management";

    private static final String PLACEHOLDER = "__slm_secret__service_client_secret__";

    private RealmResource realm;
    private ClientsResource clients;
    private ClientResource client;
    private RoleScopeResource realmRoles;
    private ProtocolMappersResource mappers;
    private List<ProtocolMapperRepresentation> existingMappers;
    private RolesResource roles;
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
        mappers = mock(ProtocolMappersResource.class);
        existingMappers = new ArrayList<>();
        when(client.getProtocolMappers()).thenReturn(mappers);
        when(mappers.getMappers()).thenAnswer(i -> existingMappers);
        when(mappers.createMapper(any(ProtocolMapperRepresentation.class)))
                .thenAnswer(i -> Response.status(201).build());
        roles = mock(RolesResource.class);
        var deviceRole = mock(RoleResource.class);
        when(realm.roles()).thenReturn(roles);
        when(roles.get(DEVICE_ROLE)).thenReturn(deviceRole);
        when(deviceRole.toRepresentation()).thenReturn(role(DEVICE_ROLE));

        issuer = new ServiceInstanceClientCredentialsIssuer(() -> realm,
                () -> "https://slm/keycloak/realms/fabos/protocol/openid-connect/token",
                () -> SM_CLIENT_ID, "https://slm/service-management");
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
        assertThat(createdMappers()).singleElement()
                .satisfies(mapper -> assertThat(mapper.getConfig()).containsEntry("included.client.audience", "basyx"));
        // the default role (contains basyx-write) is removed from the service account, nothing else
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<RoleRepresentation>> removed = ArgumentCaptor.forClass(List.class);
        verify(realmRoles).remove(removed.capture());
        assertThat(removed.getValue()).extracting(RoleRepresentation::getName).containsExactly(DEFAULT_ROLE);
        verify(realmRoles, never()).add(anyList());
    }

    private List<ProtocolMapperRepresentation> createdMappers() {
        var created = ArgumentCaptor.forClass(ProtocolMapperRepresentation.class);
        verify(mappers, org.mockito.Mockito.atLeast(0)).createMapper(created.capture());
        return created.getAllValues();
    }

    private static ProtocolMapperRepresentation mapper(String id, String name, String audience) {
        var mapper = new ProtocolMapperRepresentation();
        mapper.setId(id);
        mapper.setName(name);
        mapper.setConfig(java.util.Map.of("included.client.audience", audience));
        return mapper;
    }

    @Test
    void slmAccessAddsTheDeviceRoleAndTheServiceManagementAudience() {
        when(clients.findByClientId(clientId)).thenReturn(List.of(existing()));
        when(client.getSecret()).thenReturn(secret("current"));
        // client created by an earlier version for BaSyx access
        existingMappers.add(mapper("basyx-mapper-id", "basyx-audience", "basyx"));

        issuer.issueSecret(serviceInstanceId, new ServiceInstanceClientCredentialsIssuer.ClientAccess(false, true));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<RoleRepresentation>> added = ArgumentCaptor.forClass(List.class);
        verify(realmRoles).add(added.capture());
        assertThat(added.getValue()).extracting(RoleRepresentation::getName).containsExactly(DEVICE_ROLE);
        assertThat(createdMappers()).singleElement().satisfies(mapper -> {
            assertThat(mapper.getName()).isEqualTo("service-management-audience");
            assertThat(mapper.getProtocolMapper()).isEqualTo("oidc-audience-mapper");
            assertThat(mapper.getConfig()).containsEntry("included.client.audience", SM_CLIENT_ID)
                    .containsEntry("access.token.claim", "true");
        });
        // access of the running version is kept until the update succeeded
        verify(mappers, never()).delete(anyString());
        // the default role is still removed
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<RoleRepresentation>> removed = ArgumentCaptor.forClass(List.class);
        verify(realmRoles).remove(removed.capture());
        assertThat(removed.getValue()).extracting(RoleRepresentation::getName).containsExactly(DEFAULT_ROLE);
    }

    @Test
    void slmAccessIsIdempotentForAnExistingClient() {
        when(clients.findByClientId(clientId)).thenReturn(List.of(existing()));
        when(client.getSecret()).thenReturn(secret("current"));
        when(realmRoles.listAll()).thenReturn(List.of(role("offline_access"), role(DEVICE_ROLE)));
        existingMappers.add(mapper("sm-mapper-id", "service-management-audience", SM_CLIENT_ID));
        existingMappers.add(mapper("basyx-mapper-id", "basyx-audience", "basyx"));

        issuer.issueSecret(serviceInstanceId, new ServiceInstanceClientCredentialsIssuer.ClientAccess(true, true));

        verify(realmRoles, never()).add(anyList());
        verify(realmRoles, never()).remove(anyList());
        verify(mappers, never()).createMapper(any(ProtocolMapperRepresentation.class));
        verify(mappers, never()).delete(anyString());
    }

    @Test
    void outdatedServiceManagementAudienceIsReplaced() {
        when(clients.findByClientId(clientId)).thenReturn(List.of(existing()));
        when(client.getSecret()).thenReturn(secret("current"));
        when(realmRoles.listAll()).thenReturn(List.of(role(DEVICE_ROLE)));
        existingMappers.add(mapper("sm-mapper-id", "service-management-audience", "old-client"));

        issuer.issueSecret(serviceInstanceId, new ServiceInstanceClientCredentialsIssuer.ClientAccess(false, true));

        verify(mappers).delete("sm-mapper-id");
        assertThat(createdMappers()).singleElement()
                .satisfies(mapper -> assertThat(mapper.getConfig()).containsEntry("included.client.audience", SM_CLIENT_ID));
    }

    @Test
    void issuingKeepsAccessTheRunningVersionMayStillNeed() {
        when(clients.findByClientId(clientId)).thenReturn(List.of(existing()));
        when(client.getSecret()).thenReturn(secret("current"));
        when(realmRoles.listAll()).thenReturn(List.of(role(DEVICE_ROLE), role("offline_access")));
        existingMappers.add(mapper("sm-mapper-id", "service-management-audience", SM_CLIENT_ID));

        issuer.issueSecret(serviceInstanceId, ServiceInstanceClientCredentialsIssuer.ClientAccess.BASYX_ONLY);

        verify(realmRoles, never()).remove(anyList());
        verify(mappers, never()).delete(anyString());
    }

    @Test
    void deviceRoleAndServiceManagementAudienceAreRemovedAfterAnUpdateThatNoLongerUsesThem() {
        when(clients.findByClientId(clientId)).thenReturn(List.of(existing()));
        when(realmRoles.listAll()).thenReturn(List.of(role(DEVICE_ROLE), role("offline_access")));
        existingMappers.add(mapper("sm-mapper-id", "service-management-audience", SM_CLIENT_ID));

        issuer.removeUnusedAccess(
                versionWithOptions(option("AAS_SECRET", ServiceOptionValueType.DEPLOYMENT_VARIABLE, "AAS_CLIENT_SECRET")),
                List.of(new ServiceOptionValue("app|AAS_SECRET", "AAS_CLIENT_SECRET")), serviceInstanceId);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<RoleRepresentation>> removed = ArgumentCaptor.forClass(List.class);
        verify(realmRoles).remove(removed.capture());
        assertThat(removed.getValue()).extracting(RoleRepresentation::getName).containsExactly(DEVICE_ROLE);
        verify(realmRoles, never()).add(anyList());
        verify(mappers).delete("sm-mapper-id");
        assertThat(createdMappers()).singleElement()
                .satisfies(mapper -> assertThat(mapper.getConfig()).containsEntry("included.client.audience", "basyx"));
    }

    @Test
    void deviceRoleIsCreatedInTheRealmIfMissing() {
        when(clients.findByClientId(clientId)).thenReturn(List.of(existing()));
        when(client.getSecret()).thenReturn(secret("current"));
        var missing = mock(RoleResource.class);
        var createdRole = mock(RoleResource.class);
        when(createdRole.toRepresentation()).thenReturn(role(DEVICE_ROLE));
        when(missing.toRepresentation()).thenThrow(new jakarta.ws.rs.NotFoundException());
        when(roles.get(DEVICE_ROLE)).thenReturn(missing, createdRole);

        issuer.issueSecret(serviceInstanceId, new ServiceInstanceClientCredentialsIssuer.ClientAccess(false, true));

        var created = ArgumentCaptor.forClass(RoleRepresentation.class);
        verify(roles).create(created.capture());
        assertThat(created.getValue().getName()).isEqualTo(DEVICE_ROLE);
        verify(realmRoles).add(anyList());
    }

    @Test
    void aasAndSlmVariablesShareOneClientAndOneIssuancePerJob() throws Exception {
        when(clients.findByClientId(clientId)).thenReturn(List.of(existing()));
        when(client.getSecret()).thenReturn(secret("first"), secret("second"));
        var version = versionWithOptions(
                option("AAS_SECRET", ServiceOptionValueType.DEPLOYMENT_VARIABLE, "AAS_CLIENT_SECRET"),
                option("SLM_SECRET", ServiceOptionValueType.DEPLOYMENT_VARIABLE, "SLM_CLIENT_SECRET"));
        var values = new ArrayList<>(List.of(
                new ServiceOptionValue("app|AAS_SECRET", "AAS_CLIENT_SECRET"),
                new ServiceOptionValue("app|SLM_SECRET", "SLM_CLIENT_SECRET")));
        var secretVars = new java.util.HashMap<String, String>();

        try (var scope = issuer.applyClientSecret(version, values, serviceInstanceId)) {
            assertThat(values).extracting(ServiceOptionValue::getValue).containsExactly(PLACEHOLDER, PLACEHOLDER);
            assertThat(scope.secret()).contains("first");
            assertThat(scope.optionIds()).containsExactlyInAnyOrder("app|AAS_SECRET", "app|SLM_SECRET");
            scope.addSecretVarTo(secretVars);
        }

        verify(client, times(1)).getSecret();
        verify(client, never()).generateNewSecret();
        assertThat(values).extracting(ServiceOptionValue::getValue)
                .containsExactly("AAS_CLIENT_SECRET", "SLM_CLIENT_SECRET");
        assertThat(secretVars).containsExactly(java.util.Map.entry("service_client_secret", "first"));
        assertThat(createdMappers()).extracting(ProtocolMapperRepresentation::getName)
                .containsExactlyInAnyOrder("basyx-audience", "service-management-audience");
        verify(realmRoles).add(anyList());
    }

    @Test
    void otherSecretVariablesGetTheSecretInsteadOfThePlaceholder() throws Exception {
        when(clients.findByClientId(clientId)).thenReturn(List.of(existing()));
        when(client.getSecret()).thenReturn(secret("s3cr3t"));
        var version = versionWithOptions(
                option("SLM_SECRET", ServiceOptionValueType.DEPLOYMENT_VARIABLE, "SLM_CLIENT_SECRET"));
        var values = List.of(new ServiceOptionValue("app|SLM_SECRET", "SLM_CLIENT_SECRET"));
        var secretVars = new java.util.HashMap<String, String>();

        try (var scope = issuer.applyClientSecret(version, values, serviceInstanceId)) {
            secretVars.put("connection", "client:" + values.get(0).getValue());
            secretVars.put("artifact_url", "https://minio/a");
            scope.addSecretVarTo(secretVars);
        }

        assertThat(secretVars).containsOnly(java.util.Map.entry("connection", "client:s3cr3t"),
                java.util.Map.entry("artifact_url", "https://minio/a"),
                java.util.Map.entry("service_client_secret", "s3cr3t"));
    }

    @Test
    void issuingDoesNotDependOnTheCaller() throws Exception {
        when(clients.findByClientId(clientId)).thenReturn(List.of(existing()));
        when(client.getSecret()).thenReturn(secret("current"));
        var version = versionWithOptions(
                option("SLM_SECRET", ServiceOptionValueType.DEPLOYMENT_VARIABLE, "SLM_CLIENT_SECRET"));

        // a job started with the system token (e.g. an automatic rollback): no user, no roles, no groups
        var systemToken = new JwtAuthenticationToken(Jwt.withTokenValue("system").header("alg", "none")
                .subject("service-account-service_management").claim("azp", SM_CLIENT_ID).build(), List.of());
        try {
            SecurityContextHolder.getContext().setAuthentication(systemToken);
            var values = List.of(new ServiceOptionValue("app|SLM_SECRET", "SLM_CLIENT_SECRET"));
            try (var scope = issuer.applyClientSecret(version, values, serviceInstanceId)) {
                assertThat(scope.secret()).contains("current");
            }
            // a caller with the device role of another instance changes nothing either: the Admin API is called with
            // the service account of Service Management
            SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(
                    Jwt.withTokenValue("other").header("alg", "none").subject("x").claim("azp", "slm-service-other").build(),
                    List.of(new SimpleGrantedAuthority("ROLE_slm-device"))));
            values = List.of(new ServiceOptionValue("app|SLM_SECRET", "SLM_CLIENT_SECRET"));
            try (var scope = issuer.applyClientSecret(version, values, serviceInstanceId)) {
                assertThat(scope.secret()).contains("current");
            }
            SecurityContextHolder.clearContext();
            values = List.of(new ServiceOptionValue("app|SLM_SECRET", "SLM_CLIENT_SECRET"));
            try (var scope = issuer.applyClientSecret(version, values, serviceInstanceId)) {
                assertThat(scope.secret()).contains("current");
            }
        } finally {
            SecurityContextHolder.clearContext();
        }
        verify(client, times(3)).getSecret();
        verify(client, never()).generateNewSecret();
    }

    @Test
    void failsIfTheAudienceMapperCannotBeCreated() {
        when(clients.findByClientId(clientId)).thenReturn(List.of(existing()));
        when(mappers.createMapper(any(ProtocolMapperRepresentation.class)))
                .thenAnswer(i -> Response.status(400).build());

        assertThatThrownBy(() -> issuer.issueSecret(serviceInstanceId,
                new ServiceInstanceClientCredentialsIssuer.ClientAccess(false, true)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("service-management-audience");
        verify(client, never()).getSecret();
        verify(client, never()).generateNewSecret();
    }

    @Test
    void reusesTheCurrentSecretOfAnExistingClient() {
        // update or rollback: the running instance keeps its secret, even if the job fails or is held back
        when(clients.findByClientId(clientId)).thenReturn(List.of(existing()));
        when(client.getSecret()).thenReturn(secret("current"));

        assertThat(issuer.issueSecret(serviceInstanceId)).isEqualTo("current");
        assertThat(issuer.issueSecret(serviceInstanceId)).isEqualTo("current");

        verify(client, never()).generateNewSecret();
        verify(clients, never()).create(any());
    }

    @Test
    void takesOverTheSecretOfAClientCreatedConcurrently() {
        when(clients.findByClientId(clientId)).thenReturn(List.of(), List.of(existing()));
        when(clients.create(any())).thenReturn(Response.status(409).build());
        when(client.getSecret()).thenReturn(secret("current"));

        assertThat(issuer.issueSecret(serviceInstanceId)).isEqualTo("current");

        verify(client, never()).generateNewSecret();
        assertThat(createdMappers()).singleElement()
                .satisfies(mapper -> assertThat(mapper.getConfig()).containsEntry("included.client.audience", "basyx"));
    }

    @Test
    void generatesASecretIfTheExistingClientHasNone() {
        when(clients.findByClientId(clientId)).thenReturn(List.of(existing()));
        when(client.getSecret()).thenReturn(secret(""));
        when(client.generateNewSecret()).thenReturn(secret("generated"));

        assertThat(issuer.issueSecret(serviceInstanceId)).isEqualTo("generated");

        verify(client).generateNewSecret();
    }

    @Test
    void generatesASecretIfKeycloakReturnsNoCredential() {
        when(clients.findByClientId(clientId)).thenReturn(List.of(), List.of(existing()));
        when(clients.create(any())).thenReturn(Response.status(409).build());
        when(client.getSecret()).thenReturn(null);
        when(client.generateNewSecret()).thenReturn(secret("generated"));

        assertThat(issuer.issueSecret(serviceInstanceId)).isEqualTo("generated");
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

    @Test
    void clientIsDeletedAfterAnUpdateToAVersionWithoutClientSecret() {
        when(clients.findByClientId(clientId)).thenReturn(List.of(existing()));

        issuer.removeUnusedAccess(versionWithOptions(option("PORT", ServiceOptionValueType.INTEGER, "80")),
                List.of(new ServiceOptionValue("app|PORT", "80")), serviceInstanceId);

        verify(client).remove();
    }

    @Test
    void removingUnusedAccessIsBestEffort() {
        when(clients.findByClientId(clientId)).thenThrow(new IllegalStateException("Keycloak down"));

        issuer.removeUnusedAccess(
                versionWithOptions(option("SLM_SECRET", ServiceOptionValueType.DEPLOYMENT_VARIABLE, "SLM_CLIENT_SECRET")),
                List.of(new ServiceOptionValue("app|SLM_SECRET", "SLM_CLIENT_SECRET")), serviceInstanceId);
    }

    @Test
    void findsOnlyClientsOfServiceInstancesOnAllPages() {
        var ids = java.util.stream.Stream.generate(UUID::randomUUID).limit(101).toList();
        var all = new ArrayList<ClientRepresentation>();
        ids.forEach(id -> all.add(clientWithId("slm-service-" + id)));
        all.set(0, clientWithId("slm-service-catalog"));
        all.set(1, clientWithId("my-slm-service-" + ids.get(1)));
        when(clients.findAll("slm-service-", false, true, 0, 100)).thenReturn(all.subList(0, 100));
        when(clients.findAll("slm-service-", false, true, 100, 100)).thenReturn(all.subList(100, 101));

        assertThat(issuer.findServiceInstanceIdsWithClient()).containsExactlyInAnyOrderElementsOf(ids.subList(2, 101));
    }

    private static ClientRepresentation clientWithId(String clientId) {
        var representation = new ClientRepresentation();
        representation.setClientId(clientId);
        return representation;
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
    void appliesThePlaceholderOnlyInsideTheScopeAndOnlyForTheDeploymentVariable() throws Exception {
        when(clients.findByClientId(clientId)).thenReturn(List.of(existing()));
        when(client.getSecret()).thenReturn(secret("s3cr3t"));
        var version = versionWithOptions(
                option("CLIENT_SECRET", ServiceOptionValueType.DEPLOYMENT_VARIABLE, "AAS_CLIENT_SECRET"),
                // a STRING option whose value happens to be the variable name is left alone
                option("OTHER", ServiceOptionValueType.STRING, "AAS_CLIENT_SECRET"));
        var values = new ArrayList<>(List.of(
                new ServiceOptionValue("app|CLIENT_SECRET", "AAS_CLIENT_SECRET"),
                new ServiceOptionValue("app|OTHER", "AAS_CLIENT_SECRET")));

        try (var ignored = issuer.applyClientSecret(version, values, serviceInstanceId)) {
            assertThat(values).extracting(ServiceOptionValue::getValue).containsExactly(PLACEHOLDER, "AAS_CLIENT_SECRET");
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
        when(client.getSecret()).thenReturn(secret("s3cr3t"));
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
