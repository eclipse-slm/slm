package org.eclipse.slm.ansible_service.service.app.persistence;

import org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface AnsibleJobRepository extends JpaRepository<AnsibleJobEntity, UUID> {

    List<AnsibleJobEntity> findByOwnerOrderByCreatedAtDesc(String owner);

    List<AnsibleJobEntity> findAllByOrderByCreatedAtDesc();

    List<AnsibleJobEntity> findByStatusIn(Collection<AnsibleJobStatus> statuses);
}
