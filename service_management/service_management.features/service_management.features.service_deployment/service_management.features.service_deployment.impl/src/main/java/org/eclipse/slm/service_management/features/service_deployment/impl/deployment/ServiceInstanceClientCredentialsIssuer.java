package org.eclipse.slm.service_management.features.service_deployment.impl.deployment;

import org.eclipse.slm.ansible_service.api.SecretPlaceholder;
import org.eclipse.slm.service_management.features.change_requests.api.DeviceIdentity;
import jakarta.ws.rs.ClientErrorException;
import jakarta.ws.rs.NotFoundException;
import org.eclipse.slm.common.keycloak.config.MultiTenantKeycloakRegistration;
import org.eclipse.slm.service_management.common.api.variables.DeploymentVariableType;
import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventsRestApiConfig;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersion;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionValue;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionValueType;
import org.keycloak.admin.client.resource.ClientResource;
import org.keycloak.admin.client.resource.ProtocolMappersResource;
import org.keycloak.admin.client.resource.RealmResource;
import org.keycloak.representations.idm.ClientRepresentation;
import org.keycloak.representations.idm.ProtocolMapperRepresentation;
import org.keycloak.representations.idm.RoleRepresentation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Keycloak client credentials of a service instance: a confidential client {@code slm-service-<serviceInstanceId>}
 * with only the service account flow. The realm's default role (which contains the BaSyx write role
 * {@code basyx-write}) is removed from its service account. What the client may do depends on the client secret
 * variables the service offering version uses. Missing access is granted (idempotently, also for an existing client)
 * whenever a secret is issued, access that is no longer needed is removed after the update succeeded
 * ({@link #removeUnusedAccess}), so the running instance keeps its access if the job fails:
 * <ul>
 *     <li>{@link DeploymentVariableType#AAS_CLIENT_SECRET} (with {@code AAS_TOKEN_URL}, {@code AAS_CLIENT_ID}): an
 *     audience mapper for {@value #AUDIENCE}, i.e. read access to the BaSyx APIs.</li>
 *     <li>{@link DeploymentVariableType#SLM_CLIENT_SECRET} (with {@code SLM_API_URL}, {@code SLM_TOKEN_URL},
 *     {@code SLM_CLIENT_ID}): the realm role {@value DeviceAuditEventsRestApiConfig#DEVICE_ROLE} on the service
 *     account and an audience mapper for the client of Service Management, i.e. the instance may call the Service
 *     Management API as itself (e.g. report its device audit events, which are bound to this client).</li>
 * </ul>
 * Both variables refer to the same client and the same secret: a deploy or update job issues the secret at most once.
 *
 * <p>The secret is created with the client at the first deployment of the service instance, stays the same across
 * updates and rollbacks, and ends with the client when the service instance is undeployed (or its deployment fails).
 * Updates do not rotate it on purpose: the secret is put into the job variables before the job runs, so a rotated
 * secret would lock the running instance out as soon as an update or rollback job is prepared, even if that job fails
 * or is held back before the device is reconfigured.
 *
 * <p>The secret is never stored by Service Management: the order keeps the variable name as value of the option, the
 * secret is read from Keycloak (client created on the first deployment) when a deploy or update job is prepared
 * ({@link #applyClientSecret}). It is handed to the job only as secret variable {@value #SECRET_VAR}
 * ({@code slm_secrets.params.service_client_secret}), which the ansible service never stores and masks in the job log.
 * The compose file or manifest is a normal, stored job variable: it contains only the {@link SecretPlaceholder} of the
 * secret variable, which the ansible service replaces when it writes the variables of the job container.
 *
 * <p>The Admin API is called with the service account of Service Management (role {@code realm-admin}), never with the
 * token of the caller: issuing works the same for jobs started by a user, on behalf of someone or with the system
 * token (e.g. the automatic rollback after a failed post-deployment check).
 */
@Component
public class ServiceInstanceClientCredentialsIssuer {

    private static final Logger LOG = LoggerFactory.getLogger(ServiceInstanceClientCredentialsIssuer.class);

    public static final String CLIENT_ID_PREFIX = DeviceIdentity.CLIENT_ID_PREFIX;
    public static final String AUDIENCE = "basyx";
    public static final String AUDIENCE_MAPPER_NAME = "basyx-audience";
    public static final String SERVICE_MANAGEMENT_AUDIENCE_MAPPER_NAME = "service-management-audience";
    /** Name of the secret job variable with the issued secret ({@code slm_secrets.params.service_client_secret}). */
    public static final String SECRET_VAR = "service_client_secret";
    /** Stands for the issued secret in normal job variables (compose file, manifest). */
    static final String SECRET_PLACEHOLDER = SecretPlaceholder.of(SECRET_VAR);
    /** Client id of Service Management if none is configured (tests). */
    static final String DEFAULT_SERVICE_MANAGEMENT_CLIENT_ID = "service_management";

    private static final int CLIENT_PAGE_SIZE = 100;

    private static final String INCLUDED_CLIENT_AUDIENCE = "included.client.audience";

    private static final List<String> SECRET_VARIABLES = List.of(
            DeploymentVariableType.AAS_CLIENT_SECRET.getKey(), DeploymentVariableType.SLM_CLIENT_SECRET.getKey());

    /** What the client of a service instance may access, derived from the client secret variables in use. */
    public record ClientAccess(boolean basyx, boolean serviceManagement) {
        public static final ClientAccess BASYX_ONLY = new ClientAccess(true, false);
    }

    private final Supplier<RealmResource> realmResourceSupplier;

    private final Supplier<String> tokenUrlSupplier;

    private final Supplier<String> serviceManagementClientIdSupplier;

    private final String serviceManagementUrl;

    @Autowired
    public ServiceInstanceClientCredentialsIssuer(MultiTenantKeycloakRegistration multiTenantKeycloakRegistration,
                                                  @Value("${deployment.url}") String serviceManagementUrl) {
        this(() -> multiTenantKeycloakRegistration.getRealmResource(multiTenantKeycloakRegistration.getDefaultRealm()),
                () -> multiTenantKeycloakRegistration.getFirstOidcConfig().getTokenServerUrl(),
                () -> multiTenantKeycloakRegistration.getFirstOidcConfig().getResource(),
                serviceManagementUrl);
    }

    public ServiceInstanceClientCredentialsIssuer(Supplier<RealmResource> realmResourceSupplier,
                                                  Supplier<String> tokenUrlSupplier) {
        this(realmResourceSupplier, tokenUrlSupplier, () -> DEFAULT_SERVICE_MANAGEMENT_CLIENT_ID,
                "http://localhost:9020/service-management");
    }

    public ServiceInstanceClientCredentialsIssuer(Supplier<RealmResource> realmResourceSupplier,
                                                  Supplier<String> tokenUrlSupplier,
                                                  Supplier<String> serviceManagementClientIdSupplier,
                                                  String serviceManagementUrl) {
        this.realmResourceSupplier = realmResourceSupplier;
        this.tokenUrlSupplier = tokenUrlSupplier;
        this.serviceManagementClientIdSupplier = serviceManagementClientIdSupplier;
        this.serviceManagementUrl = serviceManagementUrl;
    }

    public static String clientId(UUID serviceInstanceId) {
        return DeviceIdentity.clientId(serviceInstanceId);
    }

    /** Token endpoint of the realm (external URL, as in the Keycloak configuration of Service Management). */
    public String tokenUrl() {
        return this.tokenUrlSupplier.get();
    }

    /**
     * External base URL of Service Management ({@code deployment.url}, set by the installation as {@code DEPLOYMENT_URL}
     * to the URL behind the reverse proxy), value of the deployment variable {@code SLM_API_URL}.
     */
    public String serviceManagementUrl() {
        return this.serviceManagementUrl;
    }

    /**
     * The options of the offering version whose value is one of the client secret deployment variables
     * ({@code AAS_CLIENT_SECRET}, {@code SLM_CLIENT_SECRET}).
     */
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
                .filter(sov -> SECRET_VARIABLES.contains(String.valueOf(sov.getValue())))
                .toList();
    }

    /**
     * Holds the issued secret while the job variables are generated and puts the variable names back as value of the
     * options when closed.
     */
    public static final class ClientSecretScope implements AutoCloseable {

        static final ClientSecretScope NONE = new ClientSecretScope(null, Set.of(), () -> { });

        private final String secret;
        private final Set<String> optionIds;
        private final Runnable restore;

        private ClientSecretScope(String secret, Set<String> optionIds, Runnable restore) {
            this.secret = secret;
            this.optionIds = optionIds;
            this.restore = restore;
        }

        /** Ids of the service options that hold the placeholder of the secret while the scope is open. */
        public Set<String> optionIds() {
            return this.optionIds;
        }

        /** The issued secret; empty if the offering version uses no client secret variable. */
        public Optional<String> secret() {
            return Optional.ofNullable(this.secret);
        }

        /**
         * Adds the issued secret (if any) as secret job variable
         * {@value ServiceInstanceClientCredentialsIssuer#SECRET_VAR}. Call it after all other secret variables were
         * added: placeholders of the secret in their values are replaced (they are only resolved in normal variables
         * by the ansible service).
         */
        public void addSecretVarTo(Map<String, String> secretVars) {
            if (this.secret != null) {
                secretVars.replaceAll((name, value) -> value == null ? null
                        : value.replace(SECRET_PLACEHOLDER, this.secret));
                secretVars.put(SECRET_VAR, this.secret);
            }
        }

        @Override
        public void close() {
            this.restore.run();
        }
    }

    /**
     * Sets the placeholder of the secret of the client of the service instance as value of the options that use a
     * client secret deployment variable ({@code AAS_CLIENT_SECRET}, {@code SLM_CLIENT_SECRET}), until the returned scope
     * is closed: generate the job variables inside a try-with-resources block, so the stored order keeps the variable
     * names, and add the secret itself with {@link ClientSecretScope#addSecretVarTo}. Issues the secret (creates the
     * client or takes the secret of the existing one, and grants the access it needs) once, and only if there are such
     * options.
     */
    public ClientSecretScope applyClientSecret(ServiceOfferingVersion serviceOfferingVersion,
                                               List<ServiceOptionValue> serviceOptionValues,
                                               UUID serviceInstanceId) {
        var secretOptionValues = clientSecretOptionValues(serviceOfferingVersion, serviceOptionValues);
        if (secretOptionValues.isEmpty()) {
            return ClientSecretScope.NONE;
        }
        var placeholders = secretOptionValues.stream().map(sov -> String.valueOf(sov.getValue())).toList();
        var secret = this.issueSecret(serviceInstanceId, accessOf(secretOptionValues));
        secretOptionValues.forEach(sov -> sov.setValue(SECRET_PLACEHOLDER));
        var optionIds = secretOptionValues.stream().map(ServiceOptionValue::getServiceOptionId)
                .collect(Collectors.toUnmodifiableSet());
        return new ClientSecretScope(secret, optionIds, () -> {
            for (int i = 0; i < secretOptionValues.size(); i++) {
                secretOptionValues.get(i).setValue(placeholders.get(i));
            }
        });
    }

    /** What the client needs for these options (which hold the names of the client secret variables). */
    private static ClientAccess accessOf(List<ServiceOptionValue> secretOptionValues) {
        var variables = secretOptionValues.stream().map(sov -> String.valueOf(sov.getValue())).toList();
        return new ClientAccess(variables.contains(DeploymentVariableType.AAS_CLIENT_SECRET.getKey()),
                variables.contains(DeploymentVariableType.SLM_CLIENT_SECRET.getKey()));
    }

    /** Whether the offering version uses a client secret variable, i.e. its instances have a client. */
    public static boolean usesClientSecret(ServiceOfferingVersion serviceOfferingVersion,
                                           List<ServiceOptionValue> serviceOptionValues) {
        return serviceOptionValues != null && serviceOfferingVersion.getServiceOptionCategories() != null
                && !clientSecretOptionValues(serviceOfferingVersion, serviceOptionValues).isEmpty();
    }

    /**
     * Removes what the client of the service instance no longer needs after a successful update to the version: access
     * of a client secret variable that is no longer used, or the whole client if none is used any more. Best effort:
     * errors are logged, the update itself is done.
     */
    public void removeUnusedAccess(ServiceOfferingVersion serviceOfferingVersion,
                                   List<ServiceOptionValue> serviceOptionValues, UUID serviceInstanceId) {
        if (!usesClientSecret(serviceOfferingVersion, serviceOptionValues)) {
            this.deleteClient(serviceInstanceId);
            return;
        }
        var clientId = clientId(serviceInstanceId);
        try {
            var clients = this.realmResourceSupplier.get().clients();
            var existing = clients.findByClientId(clientId);
            if (!existing.isEmpty()) {
                this.reconcileAccess(clients.get(existing.get(0).getId()), clientId,
                        accessOf(clientSecretOptionValues(serviceOfferingVersion, serviceOptionValues)), true);
            }
        } catch (RuntimeException e) {
            LOG.warn("Removing unused access of Keycloak client '{}' of service instance [id='{}'] failed ({})",
                    clientId, serviceInstanceId, e.getClass().getSimpleName());
        }
    }

    /** Ids of all service instances that have a client in the realm, whether the instance (still) exists or not. */
    public Set<UUID> findServiceInstanceIdsWithClient() {
        var clients = this.realmResourceSupplier.get().clients();
        var result = new HashSet<UUID>();
        List<ClientRepresentation> page;
        var first = 0;
        do {
            page = clients.findAll(CLIENT_ID_PREFIX, false, true, first, CLIENT_PAGE_SIZE);
            for (var client : page) {
                serviceInstanceIdOf(client.getClientId()).ifPresent(result::add);
            }
            first += CLIENT_PAGE_SIZE;
        } while (page.size() == CLIENT_PAGE_SIZE);
        return result;
    }

    /** The service instance of a client id; empty for any other client (the search matches parts of the id). */
    private static Optional<UUID> serviceInstanceIdOf(String clientId) {
        if (clientId == null || !clientId.startsWith(CLIENT_ID_PREFIX)) {
            return Optional.empty();
        }
        try {
            var id = UUID.fromString(clientId.substring(CLIENT_ID_PREFIX.length()));
            return clientId(id).equals(clientId) ? Optional.of(id) : Optional.empty();
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    /** Like {@link #issueSecret(UUID, ClientAccess)} with read access to the BaSyx APIs only. */
    public String issueSecret(UUID serviceInstanceId) {
        return this.issueSecret(serviceInstanceId, ClientAccess.BASYX_ONLY);
    }

    /**
     * Creates the client of the service instance, or takes over the existing one, and grants the given access (roles and
     * audience mappers; other access is kept, see {@link #removeUnusedAccess}). Returns the secret Keycloak generated for a new client, or the current secret of an
     * existing client (the secret is not rotated, see the class comment); a new secret is generated only if Keycloak
     * returns none for an existing client.
     */
    public String issueSecret(UUID serviceInstanceId, ClientAccess access) {
        var clientId = clientId(serviceInstanceId);
        var clients = this.realmResourceSupplier.get().clients();

        var existing = clients.findByClientId(clientId);
        String secret;
        if (existing.isEmpty()) {
            try (var response = clients.create(clientRepresentation(clientId))) {
                if (response.getStatus() == 201) {
                    var client = clientResource(clientId);
                    this.reconcileAccess(client, clientId, access, false);
                    secret = client.getSecret().getValue();
                    LOG.info("Created Keycloak client '{}' for service instance [id='{}']", clientId, serviceInstanceId);
                } else if (response.getStatus() == 409) {
                    // created concurrently, take over the existing client
                    var client = clientResource(clientId);
                    this.reconcileAccess(client, clientId, access, false);
                    secret = currentSecret(client, clientId);
                } else {
                    throw new IllegalStateException("Creating Keycloak client '" + clientId + "' failed with HTTP "
                            + response.getStatus());
                }
            }
        } else {
            var client = clients.get(existing.get(0).getId());
            this.reconcileAccess(client, clientId, access, false);
            secret = currentSecret(client, clientId);
        }
        if (secret == null || secret.isEmpty()) {
            throw new IllegalStateException("Keycloak returned no secret for client '" + clientId + "'");
        }
        return secret;
    }

    /** The current secret of an existing client; generates one only if the client has none. */
    private static String currentSecret(ClientResource client, String clientId) {
        var current = client.getSecret();
        if (current != null && current.getValue() != null && !current.getValue().isEmpty()) {
            LOG.debug("Reusing the secret of Keycloak client '{}'", clientId);
            return current.getValue();
        }
        LOG.info("Keycloak client '{}' has no secret, generating one", clientId);
        return client.generateNewSecret().getValue();
    }

    /** @param removeUnused whether access that is not part of {@code access} is removed */
    private void reconcileAccess(ClientResource client, String clientId, ClientAccess access, boolean removeUnused) {
        this.reconcileRealmRoles(client, clientId, access, removeUnused);
        var mappers = client.getProtocolMappers();
        var existingMappers = mappers.getMappers();
        this.reconcileMapper(mappers, existingMappers, audienceMapper(), access.basyx(), removeUnused, clientId);
        this.reconcileMapper(mappers, existingMappers,
                serviceManagementAudienceMapper(this.serviceManagementClientIdSupplier.get()),
                access.serviceManagement(), removeUnused, clientId);
    }

    /**
     * The service account of a new client gets the realm's default role, which contains {@code basyx-write}: remove
     * it, the client gets only what the access needs. The role {@code slm-device} is assigned only with access to
     * Service Management (and created in the realm if it does not exist yet), otherwise removed if
     * {@code removeUnused}.
     */
    private void reconcileRealmRoles(ClientResource client, String clientId, ClientAccess access, boolean removeUnused) {
        var realm = this.realmResourceSupplier.get();
        RoleRepresentation defaultRole = realm.toRepresentation().getDefaultRole();
        if (defaultRole == null) {
            throw new IllegalStateException("Realm has no default role, cannot restrict client '" + clientId + "'");
        }
        var serviceAccountUser = client.getServiceAccountUser();
        var realmRoles = realm.users().get(serviceAccountUser.getId()).roles().realmLevel();
        var assignedRoles = realmRoles.listAll();
        var toRemove = assignedRoles.stream()
                .filter(role -> defaultRole.getName().equals(role.getName())
                        || (removeUnused && !access.serviceManagement()
                            && DeviceAuditEventsRestApiConfig.DEVICE_ROLE.equals(role.getName())))
                .toList();
        if (!toRemove.isEmpty()) {
            realmRoles.remove(toRemove);
        }
        var hasDeviceRole = assignedRoles.stream()
                .anyMatch(role -> DeviceAuditEventsRestApiConfig.DEVICE_ROLE.equals(role.getName()));
        if (access.serviceManagement() && !hasDeviceRole) {
            realmRoles.add(List.of(deviceRole(realm)));
            LOG.info("Assigned the realm role '{}' to Keycloak client '{}'", DeviceAuditEventsRestApiConfig.DEVICE_ROLE,
                    clientId);
        }
    }

    /** The realm role {@code slm-device}; created if the realm does not have it yet. */
    private static RoleRepresentation deviceRole(RealmResource realm) {
        var roleName = DeviceAuditEventsRestApiConfig.DEVICE_ROLE;
        try {
            return realm.roles().get(roleName).toRepresentation();
        } catch (NotFoundException e) {
            var role = new RoleRepresentation();
            role.setName(roleName);
            role.setDescription("Device / edge component acting as a service instance (e.g. reports its audit "
                    + "events); never starts jobs itself. Managed by Service Management");
            try {
                realm.roles().create(role);
            } catch (ClientErrorException conflict) {
                // created concurrently
                LOG.debug("Realm role '{}' created concurrently", roleName);
            }
            LOG.info("Created the realm role '{}'", roleName);
            return realm.roles().get(roleName).toRepresentation();
        }
    }

    private void reconcileMapper(ProtocolMappersResource mappers, List<ProtocolMapperRepresentation> existingMappers,
                                 ProtocolMapperRepresentation wanted, boolean present, boolean removeUnused,
                                 String clientId) {
        var existing = existingMappers == null ? List.<ProtocolMapperRepresentation>of() : existingMappers.stream()
                .filter(mapper -> wanted.getName().equals(mapper.getName()))
                .toList();
        var upToDate = existing.stream().anyMatch(mapper -> mapper.getConfig() != null
                && wanted.getConfig().get(INCLUDED_CLIENT_AUDIENCE).equals(mapper.getConfig().get(INCLUDED_CLIENT_AUDIENCE)));
        for (var mapper : existing) {
            if (present ? !upToDate : removeUnused) {
                mappers.delete(mapper.getId());
                LOG.info("Removed audience mapper '{}' from Keycloak client '{}'", mapper.getName(), clientId);
            }
        }
        if (present && !upToDate) {
            try (var response = mappers.createMapper(wanted)) {
                if (response.getStatus() != 201 && response.getStatus() != 409) {
                    throw new IllegalStateException("Creating audience mapper '" + wanted.getName()
                            + "' of Keycloak client '" + clientId + "' failed with HTTP " + response.getStatus());
                }
            }
            LOG.info("Added audience mapper '{}' to Keycloak client '{}'", wanted.getName(), clientId);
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
        client.setDescription("Client of an SLM service instance, managed by Service Management");
        client.setProtocol("openid-connect");
        client.setEnabled(true);
        client.setPublicClient(false);
        client.setClientAuthenticatorType("client-secret");
        client.setServiceAccountsEnabled(true);
        client.setStandardFlowEnabled(false);
        client.setDirectAccessGrantsEnabled(false);
        client.setImplicitFlowEnabled(false);
        // Audience mappers are added by reconcileAccess, depending on the variables in use
        return client;
    }

    static ProtocolMapperRepresentation audienceMapper() {
        return audienceMapper(AUDIENCE_MAPPER_NAME, AUDIENCE);
    }

    static ProtocolMapperRepresentation serviceManagementAudienceMapper(String serviceManagementClientId) {
        return audienceMapper(SERVICE_MANAGEMENT_AUDIENCE_MAPPER_NAME, serviceManagementClientId);
    }

    private static ProtocolMapperRepresentation audienceMapper(String name, String audience) {
        var mapper = new ProtocolMapperRepresentation();
        mapper.setName(name);
        mapper.setProtocol("openid-connect");
        mapper.setProtocolMapper("oidc-audience-mapper");
        mapper.setConfig(Map.of(
                INCLUDED_CLIENT_AUDIENCE, audience,
                "access.token.claim", "true",
                "id.token.claim", "false"));
        return mapper;
    }
}
