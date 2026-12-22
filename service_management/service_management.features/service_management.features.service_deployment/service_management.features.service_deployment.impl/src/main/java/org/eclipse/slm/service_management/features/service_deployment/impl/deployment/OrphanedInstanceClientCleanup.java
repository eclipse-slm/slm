package org.eclipse.slm.service_management.features.service_deployment.impl.deployment;

import org.eclipse.slm.service_management.features.service_deployment.impl.jobs.ServiceJobRegistry;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancePersistence;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * Deletes Keycloak clients of service instances that do not exist (any more), so they cannot be used to report events:
 * the client is normally deleted with the instance or when its deployment fails, but only best effort (Keycloak not
 * reachable, restart, deployment without a result).
 *
 * <p>A client is only deleted if two consecutive checks found neither the instance nor a running operation for it: a
 * deployment creates the client before its operation is registered, and the instance after the operation has ended.
 */
@Component
public class OrphanedInstanceClientCleanup {

    private static final Logger LOG = LoggerFactory.getLogger(OrphanedInstanceClientCleanup.class);

    private final ServiceInstanceClientCredentialsIssuer clientCredentialsIssuer;
    private final ServiceInstancePersistence serviceInstancePersistence;
    private final ServiceJobRegistry serviceJobRegistry;

    /** Found without instance by the previous check. */
    private Set<UUID> candidates = Set.of();

    public OrphanedInstanceClientCleanup(ServiceInstanceClientCredentialsIssuer clientCredentialsIssuer,
                                         ServiceInstancePersistence serviceInstancePersistence,
                                         ServiceJobRegistry serviceJobRegistry) {
        this.clientCredentialsIssuer = clientCredentialsIssuer;
        this.serviceInstancePersistence = serviceInstancePersistence;
        this.serviceJobRegistry = serviceJobRegistry;
    }

    @Scheduled(fixedDelayString = "${service-management.deployment.orphaned-client-check-interval-ms:3600000}",
            initialDelayString = "${service-management.deployment.orphaned-client-check-initial-delay-ms:300000}")
    public synchronized void deleteOrphanedClients() {
        try {
            var orphans = new HashSet<UUID>();
            for (var serviceInstanceId : this.clientCredentialsIssuer.findServiceInstanceIdsWithClient()) {
                if (!this.serviceJobRegistry.isOperationRunning(serviceInstanceId)
                        && this.serviceInstancePersistence.getByIdUnfiltered(serviceInstanceId).isEmpty()) {
                    orphans.add(serviceInstanceId);
                }
            }
            for (var serviceInstanceId : orphans) {
                if (this.candidates.contains(serviceInstanceId)) {
                    LOG.warn("Service instance [id='{}'] does not exist, deleting its Keycloak client", serviceInstanceId);
                    this.clientCredentialsIssuer.deleteClient(serviceInstanceId);
                }
            }
            // a client that could not be deleted is found again by the next check
            this.candidates = orphans;
        } catch (RuntimeException e) {
            LOG.warn("Check for Keycloak clients without service instance failed ({})", e.getClass().getSimpleName());
        }
    }
}
