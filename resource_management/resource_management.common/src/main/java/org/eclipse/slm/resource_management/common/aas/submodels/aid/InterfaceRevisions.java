package org.eclipse.slm.resource_management.common.aas.submodels.aid;

import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tells services that work with the interfaces of many resources which AIDs they have to read again: the revision of a
 * resource changes with every change of its interfaces, and with a restart of the Resource Management. It says nothing
 * about the address of the resource, which the AID can contain, too.
 */
@Component
public class InterfaceRevisions {

    /** A new one with each start: what was changed before is not known any more. */
    private final String start = UUID.randomUUID().toString().substring(0, 8);
    private final Map<UUID, Long> changes = new ConcurrentHashMap<>();

    /** After the commit: whoever sees the new revision also reads the new interfaces. */
    @TransactionalEventListener(fallbackExecution = true)
    public void onProvidedServicesChanged(ProvidedServicesChangedEvent event) {
        changes.merge(event.resourceId(), 1L, Long::sum);
    }

    public String of(UUID resourceId) {
        return start + "-" + changes.getOrDefault(resourceId, 0L);
    }
}
