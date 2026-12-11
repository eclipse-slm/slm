package org.eclipse.slm.service_management.features.service_deployment.impl.deployment;

import jakarta.ws.rs.NotFoundException;
import org.eclipse.slm.common.keycloak.config.MultiTenantKeycloakRegistration;
import org.eclipse.slm.service_management.common.api.variables.DeploymentVariableType;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersion;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionValue;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionValueType;
import org.keycloak.admin.client.resource.ClientResource;
import org.keycloak.admin.client.resource.RealmResource;
import org.keycloak.representations.idm.ClientRepresentation;
import org.keycloak.representations.idm.ProtocolMapperRepresentation;
import org.keycloak.representations.idm.RoleRepresentation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Keycloak client credentials of a service instance, for service offerings that read the BaSyx APIs (deployment
 * variables {@link DeploymentVariableType#AAS_TOKEN_URL}, {@link DeploymentVariableType#AAS_CLIENT_ID} and
 * {@link DeploymentVariableType#AAS_CLIENT_SECRET}): a confidential client {@code slm-service-<serviceInstanceId>} with
 * only the service account flow and an audience mapper for {@value #AUDIENCE}. The realm's default role (which
 * contains the BaSyx write role {@code basyx-write}) is removed from its service account, so it can only read.
 *
 * <p>The secret is never stored: the order keeps the variable name as value of the option, the secret is issued
 * (client created, or its secret regenerated) when the compose file or manifest is generated for a deploy or update
 * job ({@link #applyClientSecret}). The client is deleted when the service instance is deleted or its deployment
 * fails.
 *
 * <p>The Admin API is called with the service account of Service Management (role {@code realm-admin}).
 */
@Component
public class ServiceInstanceClientCredentialsIssuer {

    private static final Logger LOG = LoggerFactory.getLogger(ServiceInstanceClientCredentialsIssuer.class);

    public static final String CLIENT_ID_PREFIX = "slm-service-";
    public static final String AUDIENCE = "basyx";
    public static final String AUDIENCE_MAPPER_NAME = "basyx-audience";

    private final Supplier<RealmResource> realmResourceSupplier;

    private final Supplier<String> tokenUrlSupplier;

    @Autowired
    public ServiceInstanceClientCredentialsIssuer(MultiTenantKeycloakRegistration multiTenantKeycloakRegistration) {
        this(() -> multiTenantKeycloakRegistration.getRealmResource(multiTenantKeycloakRegistration.getDefaultRealm()),
                () -> multiTenantKeycloakRegistration.getFirstOidcConfig().getTokenServerUrl());
    }

    public ServiceInstanceClientCredentialsIssuer(Supplier<RealmResource> realmResourceSupplier,
                                                  Supplier<String> tokenUrlSupplier) {
        this.realmResourceSupplier = realmResourceSupplier;
        this.tokenUrlSupplier = tokenUrlSupplier;
    }

    public static String clientId(UUID serviceInstanceId) {
        return CLIENT_ID_PREFIX + serviceInstanceId;
    }

    /** Token endpoint of the realm (external URL, as in the Keycloak configuration of Service Management). */
    public String tokenUrl() {
        return this.tokenUrlSupplier.get();
    }

    /** The options of the offering version whose value is the deployment variable {@code AAS_CLIENT_SECRET}. */
    static List<ServiceOptionValue> clientSecretOptionValues(ServiceOfferingVersion serviceOfferingVersion,
                                                             List<ServiceOptionValue> serviceOptionValues) {
        var deploymentVariableOptionIds = new ArrayList<String>();
        for (var category : serviceOfferingVersion.getServiceOptionCategories()) {
            for (var serviceOption : category.getServiceOptions()) {
                if (serviceOption.getValueType() == ServiceOptionValueType.DEPLOYMENT_VARIABLE) {
                    deploymentVariableOptionIds.add(serviceOption.getId());
                }
            }
        }
        return serviceOptionValues.stream()
                .filter(sov -> deploymentVariableOptionIds.contains(sov.getServiceOptionId()))
                .filter(sov -> DeploymentVariableType.AAS_CLIENT_SECRET.getKey().equals(String.valueOf(sov.getValue())))
                .toList();
    }

    /** Puts the variable name back as value of the options when closed. */
    public interface ClientSecretScope extends AutoCloseable {
        @Override
        void close();
    }

    /**
     * Sets the secret of the client of the service instance as value of the options that use the deployment variable
     * {@code AAS_CLIENT_SECRET}, until the returned scope is closed: generate the compose file / manifest inside a
     * try-with-resources block, so the secret does not end up in the stored order. Issues the secret (creates the
     * client or regenerates its secret) only if there are such options.
     */
    public ClientSecretScope applyClientSecret(ServiceOfferingVersion serviceOfferingVersion,
                                               List<ServiceOptionValue> serviceOptionValues,
                                               UUID serviceInstanceId) {
        var secretOptionValues = clientSecretOptionValues(serviceOfferingVersion, serviceOptionValues);
        if (secretOptionValues.isEmpty()) {
            return () -> { };
        }
        var secret = this.issueSecret(serviceInstanceId);
        secretOptionValues.forEach(sov -> sov.setValue(secret));
        return () -> secretOptionValues.forEach(sov -> sov.setValue(DeploymentVariableType.AAS_CLIENT_SECRET.getKey()));
    }

    /** Creates the client of the service instance or regenerates the secret of the existing one. */
    public String issueSecret(UUID serviceInstanceId) {
        var clientId = clientId(serviceInstanceId);
        var clients = this.realmResourceSupplier.get().clients();

        var existing = clients.findByClientId(clientId);
        String secret;
        if (existing.isEmpty()) {
            try (var response = clients.create(clientRepresentation(clientId))) {
                if (response.getStatus() == 201 || response.getStatus() == 409) {
                    // 409: created concurrently, take over the existing client
                    var client = clientResource(clientId);
                    this.removeDefaultRoleFromServiceAccount(client, clientId);
                    secret = response.getStatus() == 201
                            ? client.getSecret().getValue() : client.generateNewSecret().getValue();
                    LOG.info("Created Keycloak client '{}' for service instance [id='{}']", clientId, serviceInstanceId);
                } else {
                    throw new IllegalStateException("Creating Keycloak client '" + clientId + "' failed with HTTP "
                            + response.getStatus());
                }
            }
        } else {
            var client = clients.get(existing.get(0).getId());
            this.removeDefaultRoleFromServiceAccount(client, clientId);
            secret = client.generateNewSecret().getValue();
            LOG.info("Regenerated the secret of Keycloak client '{}' of service instance [id='{}']", clientId,
                    serviceInstanceId);
        }
        if (secret == null || secret.isEmpty()) {
            throw new IllegalStateException("Keycloak returned no secret for client '" + clientId + "'");
        }
        return secret;
    }

    /**
     * The service account of a new client gets the realm's default role, which contains {@code basyx-write}: remove
     * it, the client may only read.
     */
    private void removeDefaultRoleFromServiceAccount(ClientResource client, String clientId) {
        var realm = this.realmResourceSupplier.get();
        RoleRepresentation defaultRole = realm.toRepresentation().getDefaultRole();
        if (defaultRole == null) {
            throw new IllegalStateException("Realm has no default role, cannot restrict client '" + clientId + "'");
        }
        var serviceAccountUser = client.getServiceAccountUser();
        var realmRoles = realm.users().get(serviceAccountUser.getId()).roles().realmLevel();
        var assigned = realmRoles.listAll().stream()
                .filter(role -> defaultRole.getName().equals(role.getName()))
                .toList();
        if (!assigned.isEmpty()) {
            realmRoles.remove(assigned);
        }
    }

    /** Deletes the client of the service instance, best effort: a missing client is fine, other errors are logged. */
    public void deleteClient(UUID serviceInstanceId) {
        var clientId = clientId(serviceInstanceId);
        try {
            var clients = this.realmResourceSupplier.get().clients();
            var existing = clients.findByClientId(clientId);
            if (existing.isEmpty()) {
                LOG.debug("No Keycloak client '{}' to delete", clientId);
                return;
            }
            clients.get(existing.get(0).getId()).remove();
            LOG.info("Deleted Keycloak client '{}' of service instance [id='{}']", clientId, serviceInstanceId);
        } catch (NotFoundException e) {
            LOG.debug("Keycloak client '{}' already deleted", clientId);
        } catch (RuntimeException e) {
            LOG.warn("Deleting Keycloak client '{}' of service instance [id='{}'] failed ({})", clientId,
                    serviceInstanceId, e.getClass().getSimpleName());
        }
    }

    private ClientResource clientResource(String clientId) {
        var clients = this.realmResourceSupplier.get().clients();
        var found = clients.findByClientId(clientId);
        if (found.isEmpty()) {
            throw new IllegalStateException("Keycloak client '" + clientId + "' not found");
        }
        return clients.get(found.get(0).getId());
    }

    static ClientRepresentation clientRepresentation(String clientId) {
        var client = new ClientRepresentation();
        client.setClientId(clientId);
        client.setName(clientId);
        client.setDescription("Client of an SLM service instance (read access to the BaSyx APIs), managed by Service Management");
        client.setProtocol("openid-connect");
        client.setEnabled(true);
        client.setPublicClient(false);
        client.setClientAuthenticatorType("client-secret");
        client.setServiceAccountsEnabled(true);
        client.setStandardFlowEnabled(false);
        client.setDirectAccessGrantsEnabled(false);
        client.setImplicitFlowEnabled(false);
        client.setProtocolMappers(List.of(audienceMapper()));
        return client;
    }

    static ProtocolMapperRepresentation audienceMapper() {
        var mapper = new ProtocolMapperRepresentation();
        mapper.setName(AUDIENCE_MAPPER_NAME);
        mapper.setProtocol("openid-connect");
        mapper.setProtocolMapper("oidc-audience-mapper");
        mapper.setConfig(Map.of(
                "included.client.audience", AUDIENCE,
                "access.token.claim", "true",
                "id.token.claim", "false"));
        return mapper;
    }
}
