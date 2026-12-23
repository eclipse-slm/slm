package org.eclipse.slm.resource_management.features.cluster_capabilities.handler;

import org.eclipse.slm.common.keycloak.config.MultiTenantKeycloakRegistration;
import org.eclipse.slm.vault.client.VaultClient;
import org.eclipse.slm.vault.client.VaultClientFactory;
import org.eclipse.slm.notification_service.messaging.NotificationMessageSender;
import org.eclipse.slm.common.access.AccessControlService;
import org.eclipse.slm.resource_management.common.remote_access.RemoteAccessManager;
import org.eclipse.slm.resource_management.common.resources.ResourceJpaRepository;
import org.eclipse.slm.resource_management.features.capabilities.persistence.ClusterCapabilityServicePersistence;

abstract class AbstractClusterFunctions {

    protected final NotificationMessageSender notificationMessageSender;

    protected final MultiTenantKeycloakRegistration multiTenantKeycloakRegistration;

    protected final VaultClient vaultAdminClient;

    protected final RemoteAccessManager remoteAccessManager;

    protected final ClusterCapabilityServicePersistence clusterCapabilityServicePersistence;

    protected final ResourceJpaRepository resourceJpaRepository;

    protected final AccessControlService accessControlService;

    public AbstractClusterFunctions(NotificationMessageSender notificationMessageSender,
                                    MultiTenantKeycloakRegistration multiTenantKeycloakRegistration,
                                    ClusterCapabilityServicePersistence clusterCapabilityServicePersistence,
                                    ResourceJpaRepository resourceJpaRepository,
                                    AccessControlService accessControlService,
                                    VaultClientFactory vaultClientFactory, RemoteAccessManager remoteAccessManager) {
        this.notificationMessageSender = notificationMessageSender;
        this.multiTenantKeycloakRegistration = multiTenantKeycloakRegistration;
        this.clusterCapabilityServicePersistence = clusterCapabilityServicePersistence;
        this.resourceJpaRepository = resourceJpaRepository;
        this.accessControlService = accessControlService;
        this.vaultAdminClient = vaultClientFactory.createAdminClient();
        this.remoteAccessManager = remoteAccessManager;
    }
}
