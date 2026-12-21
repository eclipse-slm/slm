package org.eclipse.slm.service_management.features.service_deployment.impl.provenance;

import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancePersistence;
import org.springframework.stereotype.Component;

import java.util.UUID;

/** Whether a service instance is known: it has a provenance row (also after the undeployment) or exists live. */
@Component
public class KnownInstanceCheck {

    private final InstanceProvenanceService provenance;
    private final ServiceInstancePersistence persistence;

    public KnownInstanceCheck(InstanceProvenanceService provenance, ServiceInstancePersistence persistence) {
        this.provenance = provenance;
        this.persistence = persistence;
    }

    public boolean exists(UUID serviceInstanceId) {
        return provenance.exists(serviceInstanceId) || persistence.getByIdUnfiltered(serviceInstanceId).isPresent();
    }
}
