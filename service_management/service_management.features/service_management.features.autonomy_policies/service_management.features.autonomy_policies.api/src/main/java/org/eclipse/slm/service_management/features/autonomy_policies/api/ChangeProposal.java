package org.eclipse.slm.service_management.features.autonomy_policies.api;

import java.util.List;
import java.util.UUID;

/**
 * The parts of a change request an autonomy policy is evaluated against. Also the body of the dry-run endpoint, so an
 * agent can check a proposal before submitting it.
 *
 * @param changeRequestId         id of the change request, null for a dry run
 * @param action                  what the change request does with its target (e.g. UPDATE), null for a dry run
 * @param targetResourceId        target resource (optional if a service instance is given)
 * @param targetServiceInstanceId target service instance (optional if a resource is given)
 * @param riskClass               risk class of the change
 * @param changes                 structured changes (key, old value, new value, who recorded it)
 * @param evidence                evidence attached to the change (tests, KPIs, ...) and who recorded it
 * @param affectedIds             further resources and service instances the change touches besides its main target
 *                                (e.g. a rollout); counted by the rate limit, empty for a dry run
 * @param targetServiceOfferingId service offering of the target (optional): for a service instance the SLM takes it,
 *                                and the resource, from the instance; for a deployment it is the offering deployed
 *
 * <p>{@code recordedBy}: {@link #RECORDED_BY_SLM} if the SLM derived or recorded it itself; anything else (including
 * null) counts as only declared by the requester. A dry run ({@link #asDryRun()}) assumes values recorded by the SLM
 * and the action UPDATE where they are missing, to answer "would this be approved if the SLM had seen it".
 */
public record ChangeProposal(
        UUID changeRequestId,
        String action,
        UUID targetResourceId,
        UUID targetServiceInstanceId,
        Integer riskClass,
        List<Change> changes,
        List<Evidence> evidence,
        UUID targetServiceOfferingId,
        List<UUID> affectedIds
) {
    public static final String RECORDED_BY_SLM = "SLM";
    public static final String RECORDED_BY_REQUESTER = "REQUESTER";

    public ChangeProposal {
        changes = changes == null ? List.of() : List.copyOf(changes);
        evidence = evidence == null ? List.of() : List.copyOf(evidence);
        affectedIds = affectedIds == null ? List.of() : List.copyOf(affectedIds);
    }

    public ChangeProposal(UUID changeRequestId, String action, UUID targetResourceId, UUID targetServiceInstanceId,
                          Integer riskClass, List<Change> changes, List<Evidence> evidence, UUID targetServiceOfferingId) {
        this(changeRequestId, action, targetResourceId, targetServiceInstanceId, riskClass, changes, evidence,
                targetServiceOfferingId, null);
    }

    public ChangeProposal(UUID changeRequestId, String action, UUID targetResourceId, UUID targetServiceInstanceId,
                          Integer riskClass, List<Change> changes, List<Evidence> evidence) {
        this(changeRequestId, action, targetResourceId, targetServiceInstanceId, riskClass, changes, evidence, null);
    }

    /** Copy with the given target (e.g. completed with the resource and offering of the service instance). */
    public ChangeProposal withTarget(UUID resourceId, UUID serviceInstanceId, UUID serviceOfferingId) {
        return new ChangeProposal(changeRequestId, action, resourceId, serviceInstanceId, riskClass, changes, evidence,
                serviceOfferingId, affectedIds);
    }

    /** Copy for a dry run: missing recordedBy becomes SLM, a missing action UPDATE. */
    public ChangeProposal asDryRun() {
        return new ChangeProposal(changeRequestId, action == null ? "UPDATE" : action, targetResourceId,
                targetServiceInstanceId, riskClass,
                changes.stream().map(c -> c.recordedBy() == null
                        ? new Change(c.key(), c.oldValue(), c.newValue(), RECORDED_BY_SLM) : c).toList(),
                evidence.stream().map(e -> e.recordedBy() == null
                        ? new Evidence(e.type(), e.status(), e.ref(), e.summary(), RECORDED_BY_SLM) : e).toList(),
                targetServiceOfferingId, affectedIds);
    }

    public record Change(String key, String oldValue, String newValue, String recordedBy) {
        public boolean declaredByRequester() {
            return !RECORDED_BY_SLM.equals(recordedBy);
        }
    }

    public record Evidence(String type, String status, String ref, String summary, String recordedBy) {
        public boolean declaredByRequester() {
            return !RECORDED_BY_SLM.equals(recordedBy);
        }
    }
}
