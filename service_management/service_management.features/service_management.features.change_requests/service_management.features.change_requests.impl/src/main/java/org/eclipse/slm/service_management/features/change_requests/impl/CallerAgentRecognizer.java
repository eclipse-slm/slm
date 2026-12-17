package org.eclipse.slm.service_management.features.change_requests.impl;

import org.eclipse.slm.service_management.features.change_requests.api.spi.AgentRecognizer;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

/** {@link AgentRecognizer} with the rules of {@link Caller#isAgent()}; callers without a token are no agents. */
@Component
class CallerAgentRecognizer implements AgentRecognizer {

    @Override
    public boolean isAgent(Authentication authentication) {
        return authentication instanceof JwtAuthenticationToken && Caller.of(authentication).isAgent();
    }
}
