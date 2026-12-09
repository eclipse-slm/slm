package org.eclipse.slm.resource_management.features.device_integration.discovery.driver;

import org.eclipse.slm.resource_management.features.device_integration.discovery.model.DiscoveredResource;
import org.eclipse.slm.resource_management.features.device_integration.discovery.model.DiscoveryJob;

import java.util.List;

public interface DiscoveryJobListener {

    void onDiscoveryCompleted(DiscoveryJob completedDiscoveryJob, List<DiscoveredResource> discoveryResult);

}
