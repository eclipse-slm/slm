package org.eclipse.slm.service_management.features.change_requests.api.spi;

import org.springframework.security.core.Authentication;

/**
 * Whether a caller is an agent or another non-person (role slm-agent or slm-device, service account, configured agent
 * client) in the sense of the change management. Other features use it so that the notion of agent is the same
 * everywhere.
 */
public interface AgentRecognizer {

    boolean isAgent(Authentication authentication);
}
