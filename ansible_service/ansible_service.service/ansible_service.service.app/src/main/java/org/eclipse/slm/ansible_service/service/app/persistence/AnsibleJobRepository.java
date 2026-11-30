package org.eclipse.slm.ansible_service.service.app.persistence;

import org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface AnsibleJobRepository extends JpaRepository<AnsibleJobEntity, UUID> {

    /** Jobs of one owner, identified by issuer and subject. */
    List<AnsibleJobEntity> findByOwnerIssuerAndOwnerOrderByCreatedAtDesc(String ownerIssuer, String owner);

    /** All jobs of one issuer (tenant), e.g. for admins of that issuer. */
    List<AnsibleJobEntity> findByOwnerIssuerOrderByCreatedAtDesc(String ownerIssuer);

    List<AnsibleJobEntity> findByStatusIn(Collection<AnsibleJobStatus> statuses);

    /** Number of jobs of one issuer per status (statuses without jobs are missing). */
    @Query("select new org.eclipse.slm.ansible_service.service.app.persistence.StatusCount(j.status, count(j)) "
            + "from AnsibleJobEntity j where j.ownerIssuer = :issuer group by j.status")
    List<StatusCount> countByStatus(@Param("issuer") String issuer);

    long countByOwnerIssuerAndStatusAndFinishedAtGreaterThanEqual(String ownerIssuer, AnsibleJobStatus status,
                                                                  Instant finishedSince);

    /** Images used by jobs of one issuer created at or after {@code since}, with last use and number of jobs. */
    @Query("select new org.eclipse.slm.ansible_service.service.app.persistence.ImageUsage(j.image, max(j.createdAt), count(j)) "
            + "from AnsibleJobEntity j where j.ownerIssuer = :issuer and j.createdAt >= :since group by j.image")
    List<ImageUsage> findImageUsage(@Param("issuer") String issuer, @Param("since") Instant since);
}
