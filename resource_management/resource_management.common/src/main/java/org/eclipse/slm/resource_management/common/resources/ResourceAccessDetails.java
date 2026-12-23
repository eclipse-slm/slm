package org.eclipse.slm.resource_management.common.resources;

import java.util.UUID;

/**
 * What a service that works with a resource on its own must know about it.
 *
 * @param id         a requested resource the caller may read; the others are missing
 * @param changeable whether the caller may also change it. Never true because of the role
 *                   {@code slm-resource-reader}, which only allows reading.
 * @param ip         current IP address, may be {@code null}
 * @param hostname   current host name, may be {@code null}
 */
public record ResourceAccessDetails(UUID id, boolean changeable, String ip, String hostname) {
}
