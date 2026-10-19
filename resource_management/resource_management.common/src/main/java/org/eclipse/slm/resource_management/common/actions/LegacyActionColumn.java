package org.eclipse.slm.resource_management.common.actions;

/**
 * Registers a JSON column that stores action definitions, for {@link LegacyActionCheck}. The table and column names are
 * derived from the JPA mapping of {@code entityType} (all concrete entities assignable to it) and its {@code attribute}.
 */
public record LegacyActionColumn(Class<?> entityType, String attribute) {
}
