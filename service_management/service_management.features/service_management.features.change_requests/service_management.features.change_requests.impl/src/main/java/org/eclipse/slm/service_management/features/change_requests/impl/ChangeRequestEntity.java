package org.eclipse.slm.service_management.features.change_requests.impl;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import org.eclipse.slm.service_management.features.change_requests.api.Approval;
import org.eclipse.slm.service_management.features.change_requests.api.Change;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestAction;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestLogEntry;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestState;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestType;
import org.eclipse.slm.service_management.features.change_requests.api.Evidence;
import org.eclipse.slm.service_management.features.change_requests.api.RequesterType;
import org.eclipse.slm.service_management.features.change_requests.api.ReviewStatus;
import org.eclipse.slm.service_management.features.change_requests.api.ServiceOptionValueInput;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * DB representation of a change request. Value lists (changes, evidence, approvals, log, ...) are JSON columns; the
 * ids of the started jobs are a collection table, so that a job finds its change request.
 */
@Entity
@Table(name = "change_request", indexes = {
        @Index(name = "idx_change_request_resource", columnList = "targetResourceId"),
        @Index(name = "idx_change_request_instance", columnList = "targetServiceInstanceId"),
        @Index(name = "idx_change_request_state", columnList = "state")
})
class ChangeRequestEntity {

    @Id
    UUID id;

    @Version
    long version;

    @Column(nullable = false)
    String title;

    @Lob
    @Column(columnDefinition = "LONGTEXT")
    String description;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    ChangeRequestType type;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    ChangeRequestAction action;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    ChangeRequestState state;

    UUID targetResourceId;

    UUID targetServiceInstanceId;

    String targetRef;

    @Lob
    @Column(columnDefinition = "LONGTEXT")
    @Convert(converter = Converters.StringListConverter.class)
    List<String> affectedResourceIds = new ArrayList<>();

    /** Service options whose values are secret: masked in every response. */
    @Lob
    @Column(columnDefinition = "LONGTEXT")
    @Convert(converter = Converters.StringListConverter.class)
    List<String> secretOptionIds = new ArrayList<>();

    @Lob
    @Column(columnDefinition = "LONGTEXT")
    @Convert(converter = Converters.StringListConverter.class)
    List<String> affectedServiceInstanceIds = new ArrayList<>();

    String contentHash;

    Instant approvalExpiresAt;

    String executedOnBehalfOf;

    UUID deploymentCapabilityServiceId;

    UUID serviceOfferingId;

    UUID fromVersionId;

    UUID toVersionId;

    @Lob
    @Column(columnDefinition = "LONGTEXT")
    @Convert(converter = Converters.OptionValueListConverter.class)
    List<ServiceOptionValueInput> serviceOptionValues = new ArrayList<>();

    int riskClass;

    int requiredApprovals;

    String requesterSubject;

    String requesterName;

    @Enumerated(EnumType.STRING)
    RequesterType requesterType;

    String requestedViaChannel;

    String requestedViaClientId;

    String requestedViaAgentName;

    String triggerType;

    @Column(length = 2048)
    String triggerRef;

    String modelName;

    String modelVersion;

    String modelHash;

    @Column(length = 2048)
    String diffRef;

    @Lob
    @Column(columnDefinition = "LONGTEXT")
    String diffText;

    @Lob
    @Column(columnDefinition = "LONGTEXT")
    @Convert(converter = Converters.ChangeListConverter.class)
    List<Change> changes = new ArrayList<>();

    @Lob
    @Column(columnDefinition = "LONGTEXT")
    @Convert(converter = Converters.EvidenceListConverter.class)
    List<Evidence> evidence = new ArrayList<>();

    @Lob
    @Column(columnDefinition = "LONGTEXT")
    @Convert(converter = Converters.ApprovalListConverter.class)
    List<Approval> approvals = new ArrayList<>();

    @Lob
    @Column(columnDefinition = "LONGTEXT")
    @Convert(converter = Converters.StringListConverter.class)
    List<String> escalationReasons = new ArrayList<>();

    /** Owner groups of the target resource when the request was created: who is notified. */
    @Lob
    @Column(columnDefinition = "LONGTEXT")
    @Convert(converter = Converters.StringListConverter.class)
    List<String> resourceOwnerGroups = new ArrayList<>();

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "change_request_job", joinColumns = @JoinColumn(name = "change_request_id"),
            indexes = @Index(name = "idx_change_request_job_id", columnList = "job_id"))
    @Column(name = "job_id", nullable = false)
    Set<String> jobIds = new LinkedHashSet<>();

    @Column(length = 2048)
    String executionDetail;

    @Enumerated(EnumType.STRING)
    ReviewStatus reviewStatus = ReviewStatus.NOT_REQUIRED;

    Instant reviewDueAt;

    boolean archived;

    @Column(nullable = false)
    Instant createdAt;

    Instant submittedAt;

    Instant decidedAt;

    Instant finishedAt;

    @Lob
    @Column(columnDefinition = "LONGTEXT")
    @Convert(converter = Converters.LogListConverter.class)
    List<ChangeRequestLogEntry> log = new ArrayList<>();

    protected ChangeRequestEntity() {
    }

    ChangeRequestEntity(UUID id) {
        this.id = id;
    }
}
