package org.eclipse.slm.service_management.features.service_rollouts.impl;

import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.Optional;
import java.util.UUID;

/**
 * Authorization a rollout runs with in the background. The per-instance operations of the service management (access
 * check of the instance, Resource Management lookup of the service hoster, ansible job with the user's rights) need
 * the JWT of the user on whose behalf they run, so the rollout keeps the JWT of its creator (taken on create and on
 * resume).
 *
 * <p>Extension point: replace the bean (e.g. {@code @Primary}) to obtain the token in another way, e.g. by Keycloak
 * token exchange for the creator.
 */
public interface ServiceRolloutCredentials {

    void store(UUID serviceRolloutId, JwtAuthenticationToken jwtAuthenticationToken);

    /** The token to run the rollout with; empty if there is none or it expires too soon to start a job. */
    Optional<JwtAuthenticationToken> get(UUID serviceRolloutId);

    void discard(UUID serviceRolloutId);
}
