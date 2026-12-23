package org.eclipse.slm.resource_management.features.device_integration.discovery.mapper;

import org.eclipse.slm.resource_management.features.device_integration.discovery.dto.DiscoveredResourceDTO;
import org.eclipse.slm.resource_management.features.device_integration.discovery.dto.DiscoveryJobDTO;
import org.eclipse.slm.resource_management.features.device_integration.discovery.model.DiscoveredResource;
import org.eclipse.slm.resource_management.features.device_integration.discovery.model.DiscoveryJob;

import java.util.List;

public final class DiscoveryJobToDiscoveryJobDTOMapper {

    private DiscoveryJobToDiscoveryJobDTOMapper() {
    }

    public static DiscoveryJobDTO toDto(DiscoveryJob discoveryJob, List<DiscoveredResource> discoveryResult) {
        List<DiscoveredResourceDTO> resultDTOs = DiscoveredResourceMapper.INSTANCE.toDtoList(discoveryResult);
        return new DiscoveryJobDTO(
                discoveryJob.getId(),
                discoveryJob.getDriverId(),
                discoveryJob.getStartDate(),
                discoveryJob.getFinishDate(),
                discoveryJob.getState(),
                resultDTOs);
    }
}
