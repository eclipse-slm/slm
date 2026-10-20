package org.eclipse.slm.resource_management.features.capabilities.clusters.handler;

import org.eclipse.slm.common.consul.client.*;
import org.eclipse.slm.common.keycloak.config.MultiTenantKeycloakRegistration;
import org.eclipse.slm.common.vault.client.VaultClient;
import org.eclipse.slm.common.vault.client.VaultClientFactory;
import org.eclipse.slm.notification_service.messaging.NotificationMessageSender;
import org.eclipse.slm.resource_management.common.remote_access.RemoteAccessManager;
import org.eclipse.slm.resource_management.features.capabilities.clusters.MultiHostCapabilitiesConsulClient;
import org.eclipse.slm.resource_management.features.capabilities.persistence.CapabilitiesConsulClient;

abstract class AbstractClusterFunctions {

    protected final NotificationMessageSender notificationMessageSender;

    protected final MultiTenantKeycloakRegistration multiTenantKeycloakRegistration;

    protected final ConsulClient consulAdminClient;

    protected final CapabilitiesConsulClient capabilitiesConsulClient;

    protected final VaultClient vaultAdminClient;

    protected final RemoteAccessManager remoteAccessManager;

    protected MultiHostCapabilitiesConsulClient multiHostCapabilitiesConsulClient;

    public AbstractClusterFunctions(NotificationMessageSender notificationMessageSender,
                                    MultiTenantKeycloakRegistration multiTenantKeycloakRegistration,
                                    ConsulClientFactory consulClientFactory,
                                    CapabilitiesConsulClient capabilitiesConsulClient,
                                    MultiHostCapabilitiesConsulClient multiHostCapabilitiesConsulClient,
                                    VaultClientFactory vaultClientFactory, RemoteAccessManager remoteAccessManager) {
        this.notificationMessageSender = notificationMessageSender;
        this.multiTenantKeycloakRegistration = multiTenantKeycloakRegistration;
        this.consulAdminClient = consulClientFactory.createAdminClient();
        this.capabilitiesConsulClient = capabilitiesConsulClient;
        this.multiHostCapabilitiesConsulClient = multiHostCapabilitiesConsulClient;
        this.vaultAdminClient = vaultClientFactory.createAdminClient();
        this.remoteAccessManager = remoteAccessManager;
    }
}
