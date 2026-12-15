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
 *
 * <p>{@code recordedBy}: {@link #RECORDED_BY_SLM} if the SLM derived or recorded it itself,
 * {@link #RECORDED_BY_REQUESTER} if the requester only declared it; null in a dry run (treated as verified there).
 */
public record ChangeProposal(
        UUID changeRequestId,
        String action,
        UUID targetResourceId,
        UUID targetServiceInstanceId,
        Integer riskClass,
        List<Change> changes,
        List<Evidence> evidence
) {
    public static final String RECORDED_BY_SLM = "SLM";
    public static final String RECORDED_BY_REQUESTER = "REQUESTER";

    public ChangeProposal {
        changes = changes == null ? List.of() : List.copyOf(changes);
        evidence = evidence == null ? List.of() : List.copyOf(evidence);
    }

    public record Change(String key, String oldValue, String newValue, String recordedBy) {
        public boolean declaredByRequester() {
            return RECORDED_BY_REQUESTER.equalsIgnoreCase(recordedBy);
        }
    }

    public record Evidence(String type, String status, String ref, String summary, String recordedBy) {
        public boolean declaredByRequester() {
            return RECORDED_BY_REQUESTER.equalsIgnoreCase(recordedBy);
        }
    }
}
