package org.eclipse.slm.service_management.features.autonomy_policies.impl;

import org.eclipse.slm.service_management.features.change_requests.api.spi.ServiceInstanceTargets;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Service instances known to the tests, with their resource and offering. */
class FakeServiceInstanceTargets implements ServiceInstanceTargets {

    final Map<UUID, ServiceInstanceTarget> instances = new HashMap<>();

    void add(UUID instanceId, UUID resourceId, UUID offeringId) {
        instances.put(instanceId, new ServiceInstanceTarget(instanceId, resourceId, offeringId, UUID.randomUUID()));
    }

    @Override
    public Optional<ServiceInstanceTarget> resolve(UUID serviceInstanceId) {
        return Optional.ofNullable(serviceInstanceId == null ? null : instances.get(serviceInstanceId));
    }
}
