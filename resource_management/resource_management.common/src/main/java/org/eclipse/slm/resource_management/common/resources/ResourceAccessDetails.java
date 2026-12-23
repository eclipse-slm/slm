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
 * @param interfacesRevision changes with every change of the interfaces of the resource: as long as it and the address
 *                   are the same, the AID does not have to be read again
 */
public record ResourceAccessDetails(UUID id, boolean changeable, String ip, String hostname, String interfacesRevision) {
}
