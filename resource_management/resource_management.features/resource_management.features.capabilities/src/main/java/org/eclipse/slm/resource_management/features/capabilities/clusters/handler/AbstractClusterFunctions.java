package org.eclipse.slm.resource_management.features.capabilities.clusters.handler;

import org.eclipse.slm.common.keycloak.config.MultiTenantKeycloakRegistration;
import org.eclipse.slm.common.vault.client.VaultClient;
import org.eclipse.slm.common.vault.client.VaultClientFactory;
import org.eclipse.slm.notification_service.messaging.NotificationMessageSender;
import org.eclipse.slm.common.access.AccessControlService;
import org.eclipse.slm.resource_management.common.remote_access.RemoteAccessManager;
import org.eclipse.slm.resource_management.common.resources.ResourceJpaRepository;
import org.eclipse.slm.resource_management.features.capabilities.persistence.MultiHostCapabilityServicePersistence;

abstract class AbstractClusterFunctions {

    protected final NotificationMessageSender notificationMessageSender;

    protected final MultiTenantKeycloakRegistration multiTenantKeycloakRegistration;

    protected final VaultClient vaultAdminClient;

    protected final RemoteAccessManager remoteAccessManager;

    protected final MultiHostCapabilityServicePersistence multiHostCapabilityServicePersistence;

    protected final ResourceJpaRepository resourceJpaRepository;

    protected final AccessControlService accessControlService;

    public AbstractClusterFunctions(NotificationMessageSender notificationMessageSender,
                                    MultiTenantKeycloakRegistration multiTenantKeycloakRegistration,
                                    MultiHostCapabilityServicePersistence multiHostCapabilityServicePersistence,
                                    ResourceJpaRepository resourceJpaRepository,
                                    AccessControlService accessControlService,
                                    VaultClientFactory vaultClientFactory, RemoteAccessManager remoteAccessManager) {
        this.notificationMessageSender = notificationMessageSender;
        this.multiTenantKeycloakRegistration = multiTenantKeycloakRegistration;
        this.multiHostCapabilityServicePersistence = multiHostCapabilityServicePersistence;
        this.resourceJpaRepository = resourceJpaRepository;
        this.accessControlService = accessControlService;
        this.vaultAdminClient = vaultClientFactory.createAdminClient();
        this.remoteAccessManager = remoteAccessManager;
    }
}
