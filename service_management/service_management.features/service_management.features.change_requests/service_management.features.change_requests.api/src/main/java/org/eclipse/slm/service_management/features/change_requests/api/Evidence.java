package org.eclipse.slm.service_management.features.change_requests.api;

/**
 * A proof attached to the change, e.g. {@code type = "TWIN_TEST"} (test against a virtual twin), {@code "TEST_REPORT"}
 * or {@code "KPI"}, with its status, a reference (URL, artifact path) and a short summary.
 */
public record Evidence(String type, EvidenceStatus status, String ref, String summary) {
}
