package org.eclipse.slm.service_management.features.change_requests.api;

/**
 * Optional hint of the client through which the change was proposed, e.g. {@code channel = "mcp"} with the client id of
 * an agent whose token was exchanged to the user. Informational only: rights come from the token.
 */
public record RequestedVia(String channel, String clientId, String agentName) {
}
