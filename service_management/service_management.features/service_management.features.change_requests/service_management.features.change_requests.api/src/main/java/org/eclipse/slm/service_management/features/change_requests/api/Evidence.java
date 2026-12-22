package org.eclipse.slm.service_management.features.change_requests.api;

/**
 * A proof attached to the change, e.g. {@code type = "STAGING_TEST"} (test on a staging target), {@code "TEST_REPORT"}
 * or {@code "KPI"}, with its status, a reference (URL, artifact path), a short summary and who recorded it. Evidence
 * sent with a change request is always {@link RecordedBy#REQUESTER}. The SLM adds {@code "POST_DEPLOYMENT_CHECK"} on
 * submission: the newest check result of the same version content and option values ({@link RecordedBy#SLM}).
 */
public record Evidence(String type, EvidenceStatus status, String ref, String summary, RecordedBy recordedBy) {

    public Evidence(String type, EvidenceStatus status, String ref, String summary) {
        this(type, status, ref, summary, RecordedBy.REQUESTER);
    }

    public Evidence withRecordedBy(RecordedBy recordedBy) {
        return new Evidence(type, status, ref, summary, recordedBy);
    }
}
