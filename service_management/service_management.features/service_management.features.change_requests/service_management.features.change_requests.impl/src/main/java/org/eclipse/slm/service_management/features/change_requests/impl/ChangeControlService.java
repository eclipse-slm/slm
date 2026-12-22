package org.eclipse.slm.service_management.features.change_requests.impl;

import org.eclipse.slm.service_management.features.change_requests.api.ChangeControlSettings;
import org.eclipse.slm.service_management.features.change_requests.api.ResourceChangeControl;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Which resources are under change control: the resource setting, else the global one (default off). */
@Service
public class ChangeControlService {

    private final ChangeControlSettingsJpaRepository settingsRepository;

    private final ResourceChangeControlJpaRepository resourceRepository;

    public ChangeControlService(ChangeControlSettingsJpaRepository settingsRepository,
                                ResourceChangeControlJpaRepository resourceRepository) {
        this.settingsRepository = settingsRepository;
        this.resourceRepository = resourceRepository;
    }

    @Transactional(readOnly = true)
    public ChangeControlSettings getSettings() {
        var entity = this.settingsRepository.findById(ChangeControlSettingsEntity.SINGLETON_ID)
                .orElseGet(ChangeControlSettingsEntity::new);
        return new ChangeControlSettings(entity.enabledGlobally, entity.executeOnApproval, entity.defaultRiskClass,
                entity.approvalValidityHours, entity.agentRollbacksPerDay);
    }

    @Transactional
    public ChangeControlSettings saveSettings(ChangeControlSettings settings) {
        var entity = this.settingsRepository.findById(ChangeControlSettingsEntity.SINGLETON_ID)
                .orElseGet(ChangeControlSettingsEntity::new);
        entity.enabledGlobally = settings.enabledGlobally();
        entity.executeOnApproval = settings.executeOnApproval();
        entity.defaultRiskClass = settings.defaultRiskClass();
        if (settings.approvalValidityHours() < 0 || settings.agentRollbacksPerDay() < 0) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.BAD_REQUEST, "Negative values are not allowed");
        }
        entity.approvalValidityHours = settings.approvalValidityHours();
        entity.agentRollbacksPerDay = settings.agentRollbacksPerDay();
        this.settingsRepository.save(entity);
        return this.getSettings();
    }

    @Transactional(readOnly = true)
    public List<ResourceChangeControl> getResourceSettings() {
        return this.resourceRepository.findAll().stream()
                .map(e -> new ResourceChangeControl(e.resourceId, e.enabled)).toList();
    }

    @Transactional(readOnly = true)
    public Optional<ResourceChangeControl> getResourceSetting(UUID resourceId) {
        return this.resourceRepository.findById(resourceId).map(e -> new ResourceChangeControl(e.resourceId, e.enabled));
    }

    @Transactional
    public ResourceChangeControl saveResourceSetting(UUID resourceId, boolean enabled) {
        this.resourceRepository.save(new ResourceChangeControlEntity(resourceId, enabled));
        return new ResourceChangeControl(resourceId, enabled);
    }

    @Transactional
    public void deleteResourceSetting(UUID resourceId) {
        this.resourceRepository.deleteById(resourceId);
    }

    /** Those of the resources whose operations need an approved change request. */
    @Transactional(readOnly = true)
    public java.util.Set<UUID> underChangeControl(java.util.Collection<UUID> resourceIds) {
        var enabledGlobally = this.getSettings().enabledGlobally();
        var own = this.resourceRepository.findAllById(resourceIds).stream()
                .collect(java.util.stream.Collectors.toMap(e -> e.resourceId, e -> e.enabled));
        return resourceIds.stream().filter(id -> own.getOrDefault(id, enabledGlobally))
                .collect(java.util.stream.Collectors.toSet());
    }

    /** Whether operations on the resource need an approved change request. */
    @Transactional(readOnly = true)
    public boolean isUnderChangeControl(UUID resourceId) {
        if (resourceId != null) {
            var resourceSetting = this.resourceRepository.findById(resourceId);
            if (resourceSetting.isPresent()) {
                return resourceSetting.get().enabled;
            }
        }
        return this.getSettings().enabledGlobally();
    }
}
