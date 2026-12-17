package org.eclipse.slm.service_management.features.service_rollouts.api;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;
import java.util.UUID;

/** Request to create (or preview) a {@link ServiceRollout}. */
public class ServiceRolloutRequest {

    @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    private UUID serviceOfferingId;

    @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    private ServiceRolloutMode mode;

    @Schema(description = "Required for UPDATE_TO_VERSION and ROLLBACK_TO_VERSION, must be a version of the offering")
    private UUID targetServiceOfferingVersionId;

    @Schema(description = "Instances to change (all of the offering, at most the configured "
            + "maximum of targets, default 1000). Empty or null: all instances of the offering the user can access")
    private List<UUID> serviceInstanceIds;

    @Schema(description = "Only instances that currently run on this version")
    private UUID currentServiceOfferingVersionId;

    @Schema(description = "Targets changed at the same time (default 1, at most the configured maximum, "
            + "default 20)")
    private Integer maxParallel;

    @Schema(description = "The rollout pauses once this many targets failed (default 1)")
    private Integer maxFailures;

    @Schema(description = "Recorded with the rollout and in the history of each instance it updates or rolls back")
    private String reason;

    public UUID getServiceOfferingId() { return serviceOfferingId; }
    public void setServiceOfferingId(UUID serviceOfferingId) { this.serviceOfferingId = serviceOfferingId; }
    public ServiceRolloutMode getMode() { return mode; }
    public void setMode(ServiceRolloutMode mode) { this.mode = mode; }
    public UUID getTargetServiceOfferingVersionId() { return targetServiceOfferingVersionId; }
    public void setTargetServiceOfferingVersionId(UUID id) { this.targetServiceOfferingVersionId = id; }
    public List<UUID> getServiceInstanceIds() { return serviceInstanceIds; }
    public void setServiceInstanceIds(List<UUID> serviceInstanceIds) { this.serviceInstanceIds = serviceInstanceIds; }
    public UUID getCurrentServiceOfferingVersionId() { return currentServiceOfferingVersionId; }
    public void setCurrentServiceOfferingVersionId(UUID id) { this.currentServiceOfferingVersionId = id; }
    public Integer getMaxParallel() { return maxParallel; }
    public void setMaxParallel(Integer maxParallel) { this.maxParallel = maxParallel; }
    public Integer getMaxFailures() { return maxFailures; }
    public void setMaxFailures(Integer maxFailures) { this.maxFailures = maxFailures; }
    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }
}
