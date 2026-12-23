package org.eclipse.slm.resource_management.features.device_integration.discovery.mapper;

import org.eclipse.slm.resource_management.features.device_integration.discovery.dto.DiscoveredResourceDTO;
import org.eclipse.slm.resource_management.features.device_integration.discovery.model.DiscoveredResource;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.factory.Mappers;

import java.util.List;

@Mapper(componentModel = "spring")
public interface DiscoveredResourceMapper {

    DiscoveredResourceMapper INSTANCE = Mappers.getMapper(DiscoveredResourceMapper.class);

    @Mapping(target = "id", source = "assetId")
    @Mapping(target = "resultId", expression = "java(entity.getResultId() == null ? null : entity.getResultId().toString())")
    @Mapping(target = "ignored", ignore = true)
    @Mapping(target = "onboarded", ignore = true)
    DiscoveredResourceDTO toDto(DiscoveredResource entity);

    List<DiscoveredResourceDTO> toDtoList(List<DiscoveredResource> entities);
}
