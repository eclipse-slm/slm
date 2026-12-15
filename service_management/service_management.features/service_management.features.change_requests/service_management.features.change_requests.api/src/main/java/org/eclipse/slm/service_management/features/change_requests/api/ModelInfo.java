package org.eclipse.slm.service_management.features.change_requests.api;

/** The AI model that produced the change, if any. */
public record ModelInfo(String name, String version, String hash) {
}
