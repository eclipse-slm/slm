package org.eclipse.slm.resource_management.features.device_integration.discovery.driver;

import org.eclipse.slm.resource_management.features.device_integration.common.discovery.driver.DriverInfo;
import org.eclipse.slm.resource_management.features.device_integration.discovery.persistence.DiscoveredResourceRepository;
import org.eclipse.slm.resource_management.features.device_integration.discovery.persistence.DiscoveryJobRepository;
import org.springframework.stereotype.Component;

@Component
public class DiscoveryDriverClientFactory {


    private final DiscoveryJobRepository discoveryJobRepository;

    private final DiscoveredResourceRepository discoveredResourceRepository;

    public DiscoveryDriverClientFactory(DiscoveryJobRepository discoveryJobRepository,
                                        DiscoveredResourceRepository discoveredResourceRepository) {
        this.discoveryJobRepository = discoveryJobRepository;
        this.discoveredResourceRepository = discoveredResourceRepository;
    }

    public DiscoveryDriverClient createDriverClient(DriverInfo driverInfo){
        return new DiscoveryDriverClient(driverInfo, this.discoveryJobRepository, this.discoveredResourceRepository);
    }


}
