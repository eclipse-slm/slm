package org.eclipse.slm.resource_management.common.execution_targets;

/**
 * Creates request-scoped {@link ExecutionTargetsResolver.Lookups} authenticated with the caller's JWT.
 * Exchange the implementation when resources move from Consul to the RM database.
 */
public interface ExecutionTargetsLookupsFactory {

    ExecutionTargetsResolver.Lookups create(String jwt);
}
