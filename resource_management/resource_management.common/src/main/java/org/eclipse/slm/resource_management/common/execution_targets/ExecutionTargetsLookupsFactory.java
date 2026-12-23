package org.eclipse.slm.resource_management.common.execution_targets;

import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/**
 * Creates request-scoped {@link ExecutionTargetsResolver.Lookups} authenticated with the caller's JWT.
 */
public interface ExecutionTargetsLookupsFactory {

    ExecutionTargetsResolver.Lookups create(JwtAuthenticationToken jwtAuthenticationToken);
}
