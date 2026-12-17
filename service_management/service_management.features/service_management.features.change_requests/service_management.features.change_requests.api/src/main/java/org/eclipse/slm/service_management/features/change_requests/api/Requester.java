package org.eclipse.slm.service_management.features.change_requests.api;

/**
 * Who asked for the change. {@code subject} is the user id ({@code sub}) of the token, {@code name} its user name or
 * client id, {@code type} AGENT if the token has the realm role {@code slm-agent}. Set by the SLM from the token, not
 * by the client.
 */
public record Requester(String subject, String name, RequesterType type) {
}
