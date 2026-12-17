package org.eclipse.slm.service_management.features.change_requests.impl;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

interface ResourceChangeControlJpaRepository extends JpaRepository<ResourceChangeControlEntity, UUID> {
}
