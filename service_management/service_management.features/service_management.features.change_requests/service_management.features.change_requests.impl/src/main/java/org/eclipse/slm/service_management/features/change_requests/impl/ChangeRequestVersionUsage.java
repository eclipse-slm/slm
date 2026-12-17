package org.eclipse.slm.service_management.features.change_requests.impl;

import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestState;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersionUsage;
import org.springframework.stereotype.Component;

import java.util.EnumSet;
import java.util.UUID;

/**
 * A version that an approved or executing change request goes to is in use: it must not be replaced before the change
 * ran (the execution would fail anyway, because the approval is bound to the content hash).
 */
@Component
class ChangeRequestVersionUsage implements ServiceOfferingVersionUsage {

    private static final EnumSet<ChangeRequestState> PENDING_EXECUTION =
            EnumSet.of(ChangeRequestState.APPROVED, ChangeRequestState.EXECUTING);

    private final ChangeRequestJpaRepository repository;

    ChangeRequestVersionUsage(ChangeRequestJpaRepository repository) {
        this.repository = repository;
    }

    @Override
    public boolean isInUse(UUID serviceOfferingVersionId) {
        return serviceOfferingVersionId != null
                && this.repository.existsByToVersionIdAndStateIn(serviceOfferingVersionId, PENDING_EXECUTION);
    }
}
