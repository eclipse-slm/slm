package org.eclipse.slm.resource_management.common.aas.submodels.aid;

import java.util.Objects;
import java.util.UUID;

/**
 * The services reported for a resource changed (a capability with {@code slm_services} was installed or
 * uninstalled). Published as Spring event inside the transaction that changed them; {@link AidPublication} handles it
 * after the commit.
 */
public record ProvidedServicesChangedEvent(UUID resourceId) {
    public ProvidedServicesChangedEvent {
        Objects.requireNonNull(resourceId, "resourceId");
    }
}
