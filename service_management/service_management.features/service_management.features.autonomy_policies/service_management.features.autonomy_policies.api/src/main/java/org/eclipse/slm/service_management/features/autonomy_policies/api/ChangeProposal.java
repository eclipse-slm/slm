package org.eclipse.slm.service_management.features.autonomy_policies.api;

import java.util.List;
import java.util.UUID;

/**
 * The parts of a change request an autonomy policy is evaluated against. Also the body of the dry-run endpoint, so an
 * agent can check a proposal before submitting it.
 *
 * @param changeRequestId         id of the change request, null for a dry run
 * @param targetResourceId        target resource (optional if a service instance is given)
 * @param targetServiceInstanceId target service instance (optional if a resource is given)
 * @param riskClass               risk class of the change
 * @param changes                 structured changes (key, old value, new value)
 * @param evidence                evidence attached to the change (tests, KPIs, ...)
 */
public record ChangeProposal(
        UUID changeRequestId,
        UUID targetResourceId,
        UUID targetServiceInstanceId,
        Integer riskClass,
        List<Change> changes,
        List<Evidence> evidence
) {
    public ChangeProposal {
        changes = changes == null ? List.of() : List.copyOf(changes);
        evidence = evidence == null ? List.of() : List.copyOf(evidence);
    }

    public record Change(String key, String oldValue, String newValue) {
    }

    public record Evidence(String type, String status, String ref, String summary) {
    }
}
