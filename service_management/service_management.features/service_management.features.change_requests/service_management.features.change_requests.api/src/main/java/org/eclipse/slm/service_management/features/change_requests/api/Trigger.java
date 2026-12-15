package org.eclipse.slm.service_management.features.change_requests.api;

/** What led to the change, e.g. {@code type = "ALARM", ref = "<alarm id>"} or {@code type = "PROMPT", ref = "<url>"}. */
public record Trigger(String type, String ref) {
}
