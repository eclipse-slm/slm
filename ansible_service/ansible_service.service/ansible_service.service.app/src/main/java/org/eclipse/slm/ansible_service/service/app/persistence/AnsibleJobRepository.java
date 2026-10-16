package org.eclipse.slm.ansible_service.service.app.persistence;

import org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface AnsibleJobRepository extends JpaRepository<AnsibleJobEntity, UUID> {

    /** Jobs of one owner, identified by issuer and subject. */
    List<AnsibleJobEntity> findByOwnerIssuerAndOwnerOrderByCreatedAtDesc(String ownerIssuer, String owner);

    /** All jobs of one issuer (tenant), e.g. for admins of that issuer. */
    List<AnsibleJobEntity> findByOwnerIssuerOrderByCreatedAtDesc(String ownerIssuer);

    List<AnsibleJobEntity> findByStatusIn(Collection<AnsibleJobStatus> statuses);
}
