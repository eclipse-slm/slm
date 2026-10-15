package org.eclipse.slm.ansible_service.service.app.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface OutboxEntryRepository extends JpaRepository<OutboxEntryEntity, Long> {

    List<OutboxEntryEntity> findTop100BySentAtIsNullOrderByIdAsc();
}
