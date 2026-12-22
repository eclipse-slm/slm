package org.eclipse.slm.resource_management.features.device_capabilities.jobs;

import jakarta.ws.rs.NotFoundException;
import org.eclipse.slm.common.keycloak.config.MultiTenantKeycloakRegistration;
import org.eclipse.slm.resource_management.common.resources.ResourceDTO;
import org.eclipse.slm.resource_management.common.resources.ResourceEventInternalListener;
import org.keycloak.admin.client.resource.ClientResource;
import org.keycloak.admin.client.resource.RealmResource;
import org.keycloak.representations.idm.ClientRepresentation;
import org.keycloak.representations.idm.ProtocolMapperRepresentation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Issues Keycloak client credentials of a resource for capabilities whose INSTALL action sets
 * {@code issueResourceClientCredentials} (e.g. the self description service, which writes to BaSyx with a token of
 * audience {@value #AUDIENCE}): a confidential client {@code slm-resource-<resourceId>} with only the service account
 * flow enabled is created in realm {@value #REALM}, or, if it exists, its secret is regenerated. Its service account gets
 * the realm role {@value #BASYX_WRITE_ROLE}, which the BaSyx APIs require for writing.
 *
 * <p>The Admin API is called with the service account of Resource Management (client credentials of its own client,
 * see {@link MultiTenantKeycloakRegistration}), never with the user token: the service account needs the right
 * {@code manage-clients} of {@code realm-management}.
 *
 * <p>The client is deleted when the resource is deleted ({@link #onResourceDeleted}) and when the last capability
 * with the flag is uninstalled from the resource (see {@code CapabilityJobServiceImpl}).
 */
@Component
public class ResourceClientCredentialsIssuer implements ResourceEventInternalListener {

    private static final Logger LOG = LoggerFactory.getLogger(ResourceClientCredentialsIssuer.class);

    public static final String CLIENT_ID_VAR = "resource_client_id";
    public static final String CLIENT_SECRET_VAR = "resource_client_secret";

    public static final String REALM = "fabos";
    public static final String CLIENT_ID_PREFIX = "slm-resource-";
    public static final String AUDIENCE = "basyx";
    public static final String BASYX_WRITE_ROLE = "basyx-write";
    public static final String AUDIENCE_MAPPER_NAME = "basyx-audience";

    private final Supplier<RealmResource> realmResourceSupplier;

    @Autowired
    public ResourceClientCredentialsIssuer(MultiTenantKeycloakRegistration multiTenantKeycloakRegistration) {
        this(() -> multiTenantKeycloakRegistration.getRealmResource(REALM));
    }

    ResourceClientCredentialsIssuer(Supplier<RealmResource> realmResourceSupplier) {
        this.realmResourceSupplier = realmResourceSupplier;
    }

    public static String clientId(UUID resourceId) {
        return CLIENT_ID_PREFIX + resourceId;
    }

    /**
     * Creates the client of the resource or regenerates the secret of the existing one.
     *
     * @return secret variables for the job: {@value #CLIENT_ID_VAR} and {@value #CLIENT_SECRET_VAR}
     */
    public Map<String, String> issueSecretVars(UUID resourceId) {
        var clientId = clientId(resourceId);
        var clients = this.realmResourceSupplier.get().clients();

        var existing = clients.findByClientId(clientId);
        String secret;
        if (existing.isEmpty()) {
            try (var response = clients.create(clientRepresentation(clientId))) {
                if (response.getStatus() == 201) {
                    secret = clientResource(clientId).getSecret().getValue();
                    LOG.info("Created Keycloak client '{}' for resource [id='{}']", clientId, resourceId);
                } else if (response.getStatus() == 409) {
                    // created concurrently: take over the existing client
                    secret = clientResource(clientId).generateNewSecret().getValue();
                } else {
                    throw new IllegalStateException("Creating Keycloak client '" + clientId + "' failed with HTTP "
                            + response.getStatus());
                }
            }
        } else {
            secret = clients.get(existing.get(0).getId()).generateNewSecret().getValue();
            LOG.info("Regenerated the secret of Keycloak client '{}' of resource [id='{}']", clientId, resourceId);
        }
        if (secret == null || secret.isEmpty()) {
            throw new IllegalStateException("Keycloak returned no secret for client '" + clientId + "'");
        }
        this.assignBasyxWriteRole(clientId);
        return Map.of(CLIENT_ID_VAR, clientId, CLIENT_SECRET_VAR, secret);
    }

    /** Idempotent: Keycloak ignores roles that are already assigned. */
    private void assignBasyxWriteRole(String clientId) {
        var realm = this.realmResourceSupplier.get();
        var serviceAccountId = clientResource(clientId).getServiceAccountUser().getId();
        realm.users().get(serviceAccountId).roles().realmLevel()
                .add(List.of(realm.roles().get(BASYX_WRITE_ROLE).toRepresentation()));
    }

    /** Deletes the client of the resource, best effort: a missing client is fine, other errors are only logged. */
    public void deleteClient(UUID resourceId) {
        var clientId = clientId(resourceId);
        try {
            var clients = this.realmResourceSupplier.get().clients();
            var existing = clients.findByClientId(clientId);
            if (existing.isEmpty()) {
                LOG.debug("No Keycloak client '{}' to delete", clientId);
                return;
            }
            clients.get(existing.get(0).getId()).remove();
            LOG.info("Deleted Keycloak client '{}' of resource [id='{}']", clientId, resourceId);
        } catch (NotFoundException e) {
            LOG.debug("Keycloak client '{}' already deleted", clientId);
        } catch (RuntimeException e) {
            LOG.warn("Deleting Keycloak client '{}' of resource [id='{}'] failed ({})", clientId, resourceId,
                    e.getClass().getSimpleName());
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
        client.setDescription("Client of an SLM resource, managed by Resource Management");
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

    //region ResourceEventInternalListener
    @Override
    public void onResourceCreated(ResourceDTO resourceDTO) {
    }

    @Override
    public void onResourceUpdated(ResourceDTO resourceDTO) {
    }

    @Override
    public void onResourceDeleted(ResourceDTO resourceDTO) {
        this.deleteClient(resourceDTO.getId());
    }
    //endregion ResourceEventInternalListener
}
