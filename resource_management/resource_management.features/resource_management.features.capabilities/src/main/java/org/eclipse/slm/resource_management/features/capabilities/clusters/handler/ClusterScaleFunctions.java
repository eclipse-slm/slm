package org.eclipse.slm.resource_management.features.capabilities.clusters.handler;

import org.eclipse.slm.common.keycloak.config.MultiTenantKeycloakRegistration;
import org.eclipse.slm.common.utils.keycloak.KeycloakTokenUtil;
import org.eclipse.slm.common.vault.client.VaultClientFactory;
import org.eclipse.slm.notification_service.messaging.NotificationEventMessage;
import org.eclipse.slm.notification_service.messaging.NotificationMessageSender;
import org.eclipse.slm.notification_service.model.NotificationCategory;
import org.eclipse.slm.notification_service.model.NotificationEventType;
import org.eclipse.slm.notification_service.model.NotificationSubCategory;
import org.eclipse.slm.common.access.AccessControlService;
import org.eclipse.slm.resource_management.common.exceptions.ResourceNotFoundException;
import org.eclipse.slm.resource_management.common.remote_access.RemoteAccessManager;
import org.eclipse.slm.resource_management.common.resources.ResourceJpaRepository;
import org.eclipse.slm.resource_management.features.capabilities.clusters.*;
import org.eclipse.slm.resource_management.features.capabilities.clusters.model.ClusterMemberType;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.ActionType;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.AnsibleAction;
import org.eclipse.slm.resource_management.features.capabilities.persistence.MultiHostCapabilityServicePersistence;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.*;

/**
 * Adds resources to and removes resources from clusters. The SCALE_UP / SCALE_DOWN action runs as job of the
 * ansible_service (correlation {@link ClusterJob#CORRELATION_TYPE_SCALE}); {@link ClusterJobEventHandler} calls
 * {@link #completeScale} after a successful job.
 */
@Component
public class ClusterScaleFunctions extends AbstractClusterFunctions {

    private final static Logger LOG = LoggerFactory.getLogger(ClusterScaleFunctions.class);

    private final ClusterJobRegistry clusterJobRegistry;

    public ClusterScaleFunctions(
            NotificationMessageSender notificationMessageSender,
            MultiTenantKeycloakRegistration multiTenantKeycloakRegistration,
            MultiHostCapabilityServicePersistence multiHostCapabilityServicePersistence,
            ResourceJpaRepository resourceJpaRepository,
            AccessControlService accessControlService,
            VaultClientFactory vaultClientFactory,
            RemoteAccessManager remoteAccessManager,
            ClusterJobRegistry clusterJobRegistry) {
        super(
                notificationMessageSender,
                multiTenantKeycloakRegistration,
                multiHostCapabilityServicePersistence,
                resourceJpaRepository,
                accessControlService,
                vaultClientFactory,
                remoteAccessManager);
        this.clusterJobRegistry = clusterJobRegistry;
    }

    /**
     * Submits the SCALE_UP action of the cluster for the resource to add.
     *
     * @return the id of the ansible job; {@code null} if the cluster or a scalable member type was not found or the
     * outcome of the submission is unknown
     * @throws ResourceNotFoundException if the resource has no remote access
     * @throws ResponseStatusException   if the ansible_service rejected the job (see {@link ClusterJobRegistry#submit})
     */
    //TODO: Make one function for scaleUp/scaleDown because scaleUp/Down almost identical
    public UUID scaleUp(
            JwtAuthenticationToken jwtAuthenticationToken,
            UUID clusterServiceId,
            UUID resourceId
    ) throws ResourceNotFoundException {
        Optional<MultiHostCapabilityService> serviceOptional = multiHostCapabilityServicePersistence.getById(
                clusterServiceId
        );

        if(serviceOptional.isEmpty()) {
            LOG.warn("Cluster with id = \""+clusterServiceId+"\" has no been found.");
            return null;
        }

        MultiHostCapabilityService service = serviceOptional.get();
        AnsibleAction scaleUpAction = (AnsibleAction) service.getCapability().getActions().get(ActionType.SCALE_UP);
        Optional<ClusterMemberType> clusterMemberTypeOptional = service.getCapability().getClusterMemberTypes()
                .stream()
                .findFirst();

        if(clusterMemberTypeOptional.isEmpty()) {
            LOG.warn("Cluster with id = \""+service.getServiceId()+"\" has no cluster member types which are scalable.");
            return null;
        }

        var clusterJob = this.submitScaleJob(jwtAuthenticationToken, service, resourceId, clusterMemberTypeOptional.get().getName(), scaleUpAction,
                new ScaleUpOperation(resourceId, clusterMemberTypeOptional.get()), "add it to");
        return clusterJob.getAnsibleJobId();
    }

    /**
     * Submits the SCALE_DOWN action of the cluster for the resource to remove.
     *
     * @return the id of the ansible job; {@code null} if the cluster was not found or the outcome of the submission is
     * unknown
     * @throws ResourceNotFoundException if the resource has no remote access
     * @throws ResponseStatusException   if the ansible_service rejected the job (see {@link ClusterJobRegistry#submit})
     */
    public UUID scaleDown(
            JwtAuthenticationToken jwtAuthenticationToken,
            UUID clusterServiceId,
            UUID resourceId
    ) throws ResourceNotFoundException {
        Optional<MultiHostCapabilityService> serviceOptional = multiHostCapabilityServicePersistence.getById(
                clusterServiceId
        );

        if(serviceOptional.isEmpty())
            return null;

        MultiHostCapabilityService service = serviceOptional.get();
        AnsibleAction scaleDownAction = (AnsibleAction) service.getCapability().getActions().get(ActionType.SCALE_DOWN);

        var clusterJob = this.submitScaleJob(jwtAuthenticationToken, service, resourceId, null, scaleDownAction,
                new ScaleDownOperation(resourceId), "remove it from");
        return clusterJob.getAnsibleJobId();
    }

    private ClusterJob submitScaleJob(JwtAuthenticationToken jwtAuthenticationToken, MultiHostCapabilityService service,
                                      UUID resourceId, String memberType, AnsibleAction action,
                                      ScaleOperation scaleOperation, String operationDescription) throws ResourceNotFoundException {
        var remoteAccessesOfResource = this.remoteAccessManager.getRemoteAccessesOfResource(resourceId, jwtAuthenticationToken);
        if (remoteAccessesOfResource.isEmpty()){
            LOG.error("Could not find RemoteAccessService for resource (id='" + resourceId + "') in order to "
                    + operationDescription + " cluster ('" + service.getServiceName() + "'). Aborting!");
            throw new ResourceNotFoundException(resourceId);
        }

        Map<String, Object> vars = new HashMap<>();
        vars.put("resource_service_id", service.getServiceName());
        vars.put("resource_to_add_service_id", remoteAccessesOfResource.get(0).getId().toString());

        var clusterJob = new ClusterJob(ClusterJob.CORRELATION_TYPE_SCALE, service,
                KeycloakTokenUtil.getUserUuid(jwtAuthenticationToken));
        clusterJob.setScaleOperation(scaleOperation);
        // The current cluster members and the resource to add / remove (group scale_target) are the hosts of the job
        this.clusterJobRegistry.submit(clusterJob, KeycloakTokenUtil.getToken(jwtAuthenticationToken), action,
                ClusterTargets.ofScale(service, resourceId, memberType), vars, null);

        return clusterJob;
    }

    /** Applies the scale operation to the cluster in the DB after its job succeeded and notifies the user. */
    public void completeScale(ClusterJob clusterJob) {
        MultiHostCapabilityService multiHostCapabilityService = clusterJob.getMultiHostCapabilityService();
        ScaleOperation scaleOperation = clusterJob.getScaleOperation();

        Optional<MultiHostCapabilityService> serviceOptional =
                this.multiHostCapabilityServicePersistence.getById(multiHostCapabilityService.getServiceId());
        if (serviceOptional.isPresent()) {
            MultiHostCapabilityService service = serviceOptional.get();
            if (scaleOperation instanceof ScaleUpOperation scaleUpOperation) {
                service.applyScaleUp(scaleUpOperation);
            } else if (scaleOperation instanceof ScaleDownOperation && service.getMemberMapping() != null) {
                service.getMemberMapping().remove(scaleOperation.getResourceId());
            }
            this.multiHostCapabilityServicePersistence.update(service);
        }

        this.notificationMessageSender.sendMessage(new NotificationEventMessage(
                clusterJob.getUserUuid(),
                NotificationCategory.RESOURCES, NotificationSubCategory.CLUSTER, NotificationEventType.MODIFIED,
                null
        ));
    }
}
