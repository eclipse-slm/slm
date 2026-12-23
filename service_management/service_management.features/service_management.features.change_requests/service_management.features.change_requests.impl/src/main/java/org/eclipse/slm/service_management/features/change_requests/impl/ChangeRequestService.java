package org.eclipse.slm.service_management.features.change_requests.impl;

import java.util.stream.Stream;
import org.eclipse.slm.service_management.features.change_requests.api.Approval;
import org.eclipse.slm.service_management.features.change_requests.api.ApprovalDecision;
import org.eclipse.slm.service_management.features.change_requests.api.ApproverType;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequest;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestAction;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestCreateRequest;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestEventType;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestLogEntry;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestState;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestType;
import org.eclipse.slm.service_management.features.change_requests.api.DecisionRequest;
import org.eclipse.slm.service_management.features.change_requests.api.Change;
import org.eclipse.slm.service_management.features.change_requests.api.RecordedBy;
import org.eclipse.slm.service_management.features.change_requests.api.RequesterType;
import org.eclipse.slm.service_management.features.change_requests.api.ReviewStatus;
import org.eclipse.slm.service_management.features.change_requests.api.RiskClass;
import org.eclipse.slm.service_management.features.change_requests.api.events.ChangeRequestEvent;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ApprovalEvaluation;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ApprovalPolicyEvaluator;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ApprovalValidity;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ApproverResolver;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ChangeRequestNotes;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ChangeRequestQueries;
import org.eclipse.slm.service_management.features.service_deployment.api.events.ServiceOperationFinishedEvent;
import org.eclipse.slm.service_management.features.service_deployment.api.events.ServiceOperationType;
import org.eclipse.slm.service_management.features.change_requests.api.guard.ChangeRequestExecutionScope;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ChangeRequestActionHandler;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ChangeRequestCompletion;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ExecutionResult;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ExecutionStatus;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ChangeRequestExecutions;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ChangeRequestProposals;
import org.eclipse.slm.service_management.features.change_requests.api.spi.PlannedChangeActionHandler;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ServiceInstanceVersionHistory;
import org.eclipse.slm.service_management.features.change_requests.api.spi.SystemChangeRequests;
import org.eclipse.slm.service_management.features.change_requests.api.spi.VersionContentHash;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Life cycle of change requests: create, submit (approval rule of the risk class and the approval policies), approve /
 * reject by persons, execute (automatically on approval or on request), completion from the job result, review after
 * an automatic approval, emergency execution by administrators.
 *
 * <p>Rules that hold for every risk class: agents never approve, execute or review; nobody approves their own request;
 * every approver is a different person; the risk class can be raised, never lowered, by an approver; agents cannot
 * propose classes closed to them. Every step is logged on the request and published as {@link ChangeRequestEvent}.
 */
@Service
public class ChangeRequestService implements ChangeRequestQueries, ChangeRequestCompletion, ChangeRequestExecutions,
        ChangeRequestProposals, SystemChangeRequests, ChangeRequestNotes {

    private static final Logger LOG = LoggerFactory.getLogger(ChangeRequestService.class);

    static final String ROLLBACK_APPROVER_REF = "rule:rollback-needs-no-approval";

    static final String EMERGENCY_APPROVER_REF = "rule:emergency";

    static final java.time.Duration EMERGENCY_REVIEW_PERIOD = java.time.Duration.ofDays(1);

    private static final Set<ChangeRequestState> ALL_STATES = EnumSet.allOf(ChangeRequestState.class);

    private final ChangeRequestJpaRepository repository;

    private final RiskClassService riskClassService;

    private final ChangeControlService changeControlService;

    private final ApproverResolver approverResolver;

    private final ObjectProvider<ApprovalPolicyEvaluator> evaluators;

    private final ObjectProvider<ChangeRequestActionHandler> handlers;

    private ObjectProvider<ServiceInstanceVersionHistory> versionHistory;

    /** Identity of the SLM (role slm-system) for executions; without it the deciding person's token is used. */
    private Supplier<JwtAuthenticationToken> systemAuthentication;

    private ObjectProvider<VersionContentHash> versionContentHash;

    @Autowired(required = false)
    void setVersionContentHash(ObjectProvider<VersionContentHash> versionContentHash) {
        this.versionContentHash = versionContentHash;
    }

    private ObjectProvider<ApprovalValidity> approvalValidity;

    @Autowired(required = false)
    void setApprovalValidity(ObjectProvider<ApprovalValidity> approvalValidity) {
        this.approvalValidity = approvalValidity;
    }

    @Autowired(required = false)
    void setVersionHistory(ObjectProvider<ServiceInstanceVersionHistory> versionHistory) {
        this.versionHistory = versionHistory;
    }

    @Autowired(required = false)
    void setSystemAuthentication(@Qualifier("systemAuthenticationSupplier")
                                 Supplier<JwtAuthenticationToken> systemAuthentication) {
        this.systemAuthentication = systemAuthentication;
    }

    private final ResourceAccess resourceAccess;

    private final ApplicationEventPublisher eventPublisher;

    private final Clock clock;

    private static final Set<ChangeRequestState> BEFORE_EXECUTION = Set.of(ChangeRequestState.DRAFT,
            ChangeRequestState.SUBMITTED, ChangeRequestState.APPROVED);

    private static final Set<ChangeRequestState> OPEN_STATES = Set.of(ChangeRequestState.DRAFT,
            ChangeRequestState.SUBMITTED, ChangeRequestState.APPROVED, ChangeRequestState.EXECUTING);

    private final Object plannedChangesLock = new Object();

    private TransactionOperations transactions = TransactionOperations.withoutTransaction();

    @Autowired(required = false)
    void setTransactionManager(PlatformTransactionManager transactionManager) {
        this.transactions = new TransactionTemplate(transactionManager);
    }

    @Autowired
    public ChangeRequestService(ChangeRequestJpaRepository repository, RiskClassService riskClassService,
                                ChangeControlService changeControlService, ApproverResolver approverResolver,
                                ObjectProvider<ApprovalPolicyEvaluator> evaluators, ObjectProvider<ChangeRequestActionHandler> handlers,
                                ResourceAccess resourceAccess, ApplicationEventPublisher eventPublisher) {
        this(repository, riskClassService, changeControlService, approverResolver, evaluators, handlers,
                resourceAccess, eventPublisher, Clock.systemUTC());
    }

    ChangeRequestService(ChangeRequestJpaRepository repository, RiskClassService riskClassService,
                         ChangeControlService changeControlService, ApproverResolver approverResolver,
                         ObjectProvider<ApprovalPolicyEvaluator> evaluators, ObjectProvider<ChangeRequestActionHandler> handlers,
                         ResourceAccess resourceAccess, ApplicationEventPublisher eventPublisher, Clock clock) {
        this.repository = repository;
        this.riskClassService = riskClassService;
        this.changeControlService = changeControlService;
        this.approverResolver = approverResolver;
        this.evaluators = evaluators;
        this.handlers = handlers;
        this.resourceAccess = resourceAccess;
        this.eventPublisher = eventPublisher;
        this.clock = clock;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Create, submit, withdraw

    public ChangeRequest create(ChangeRequestCreateRequest request, Caller caller) {
        return this.create(request, caller, ChangeRequestType.STANDARD);
    }

    ChangeRequest create(ChangeRequestCreateRequest request, Caller caller, ChangeRequestType type) {
        if (request.action() == null) {
            throw badRequest("action is required");
        }
        if (request.title() == null || request.title().isBlank()) {
            throw badRequest("title is required");
        }
        var planned = this.plannedHandlerFor(request.action());
        if (planned.isEmpty() || request.targetRef() == null) {
            return this.createNew(request, caller, type);
        }
        // one at a time: at most one open change request per plan
        synchronized (this.plannedChangesLock) {
            var open = this.repository.findByTargetRefAndStateIn(request.targetRef(), OPEN_STATES).stream().findFirst();
            return open.isPresent() ? this.proposedAgain(open.get(), planned.get(), request, caller, type)
                    : this.createNew(request, caller, type);
        }
    }

    private ChangeRequest proposedAgain(ChangeRequestEntity entity, PlannedChangeActionHandler handler,
                                        ChangeRequestCreateRequest request, Caller caller, ChangeRequestType type) {
        handler.resolve(request, caller.jwt());   // whether the caller may propose it at all
        if (type != ChangeRequestType.STANDARD) {
            throw conflict("Change request [" + entity.id + "] for this change is still " + entity.state
                    + ", withdraw it and plan the change again");
        }
        return entity.state == ChangeRequestState.DRAFT && !Boolean.FALSE.equals(request.submit())
                ? this.submitCreated(entity.id, caller) : ChangeRequestMapper.toDto(entity);
    }

    private ChangeRequest createNew(ChangeRequestCreateRequest request, Caller caller, ChangeRequestType type) {
        var planned = this.plannedHandlerFor(request.action());
        var entity = new ChangeRequestEntity(UUID.randomUUID());
        entity.title = request.title();
        entity.description = request.description();
        entity.type = type;
        entity.action = request.action();
        entity.state = ChangeRequestState.DRAFT;
        entity.createdAt = this.clock.instant();
        var target = this.handlerFor(entity.action).resolve(request, caller.jwt());
        entity.targetResourceId = target.targetResourceId();
        entity.targetServiceInstanceId = target.targetServiceInstanceId();
        entity.targetRef = target.targetRef();
        entity.affectedResourceIds = ChangeRequestMapper.strings(nullToEmpty(target.affectedResourceIds()));
        entity.affectedServiceInstanceIds = ChangeRequestMapper.strings(nullToEmpty(target.affectedServiceInstanceIds()));
        entity.serviceOfferingId = target.serviceOfferingId();
        entity.deploymentCapabilityServiceId = target.deploymentCapabilityServiceId();
        entity.fromVersionId = target.fromVersionId();
        entity.toVersionId = target.toVersionId();
        if (entity.affectedResourceIds.isEmpty()) {
            throw badRequest("The change request has no target");
        }
        // proposed by a service for a person: the handler has checked the rights of this person
        var proposedFor = planned.flatMap(handler -> handler.proposedFor(request, caller.jwt()));
        for (var resourceId : affectedResources(entity)) {
            if (proposedFor.isEmpty() && !caller.isAdmin() && !this.resourceAccess.mayRead(caller, resourceId)) {
                throw new AccessDeniedException("No access to resource [" + resourceId + "]");
            }
        }

        var ownerGroups = new java.util.LinkedHashSet<String>();
        for (var resourceId : affectedResources(entity)) {
            ownerGroups.addAll(this.resourceAccess.ownerGroups(caller, resourceId));
        }
        entity.resourceOwnerGroups = new ArrayList<>(ownerGroups);

        // the requester classifies the change, but cannot go below the configured default class (only an
        // administrator can): a self-chosen low class must not open automatic approval
        var defaultRiskClass = this.changeControlService.getSettings().defaultRiskClass();
        var riskClassLevel = request.riskClass() == null ? defaultRiskClass
                : caller.isAdmin() ? request.riskClass() : Math.max(request.riskClass(), defaultRiskClass);
        var riskClass = this.riskClassService.get(riskClassLevel);
        requireAgentMayPropose(riskClass, caller);
        entity.riskClass = riskClass.level();

        var requester = proposedFor.orElseGet(caller::asRequester);
        entity.requesterSubject = requester.subject();
        entity.requesterName = requester.name();
        entity.requesterType = requester.type();
        if (request.requestedVia() != null) {
            entity.requestedViaChannel = request.requestedVia().channel();
            entity.requestedViaClientId = request.requestedVia().clientId();
            entity.requestedViaAgentName = request.requestedVia().agentName();
        }
        // the client the request came through is taken from the token, not from what the client claims
        var authorizedParty = caller.jwt().getToken().getClaimAsString("azp");
        if (authorizedParty != null && !authorizedParty.isBlank()) {
            entity.requestedViaClientId = authorizedParty;
        }
        if (request.trigger() != null) {
            entity.triggerType = request.trigger().type();
            entity.triggerRef = request.trigger().ref();
        }
        if (request.model() != null) {
            entity.modelName = request.model().name();
            entity.modelVersion = request.model().version();
            entity.modelHash = request.model().hash();
        }
        entity.diffRef = request.diffRef();
        entity.secretOptionIds = new ArrayList<>(this.handlerFor(entity.action).secretOptionIds(request, target));
        var currentOptionValues = nullToEmpty(request.serviceOptionValues()).isEmpty() ? java.util.Map.<String, String>of()
                : this.handlerFor(entity.action).currentOptionValues(target);
        var derived = new ArrayList<>(derivedChanges(entity, request, currentOptionValues));
        planned.ifPresent(handler -> derived.addAll(handler.plannedChanges(request)));
        entity.changes = new ArrayList<>(maskSecrets(mergeChanges(derived, request.changes()),
                entity.secretOptionIds));
        // evidence sent by the requester is declared, not verified
        entity.evidence = new ArrayList<>(nullToEmpty(request.evidence()).stream()
                .map(e -> e.withRecordedBy(RecordedBy.REQUESTER)).toList());
        entity.serviceOptionValues = new ArrayList<>(nullToEmpty(request.serviceOptionValues()));
        // the diff is built by the SLM from what the change does; a diff text sent by the requester is ignored
        entity.diffText = this.diffOf(entity);

        this.log(entity, ChangeRequestEventType.CREATED, caller.name(), null);
        entity = this.repository.save(entity);
        this.publish(entity, ChangeRequestEventType.CREATED);

        if (type == ChangeRequestType.STANDARD && !Boolean.FALSE.equals(request.submit())) {
            return this.submitCreated(entity.id, caller);
        }
        return ChangeRequestMapper.toDto(entity);
    }

    /**
     * Submits the change request: the approval rules and policies decide in one transaction (policies may lock and
     * count), the execution after an automatic approval starts after it.
     */
    public ChangeRequest submit(UUID id, Caller caller) {
        requireRequesterOrAdmin(this.load(id), caller);
        return this.submitCreated(id, caller);
    }

    /** Submits for a caller whose right to propose the change was checked. */
    private ChangeRequest submitCreated(UUID id, Caller caller) {
        var entity = this.transactions.execute(status -> this.decideOnSubmit(id, caller));
        if (entity.state == ChangeRequestState.APPROVED) {
            return this.executeIfConfigured(entity, caller);
        }
        return ChangeRequestMapper.toDto(entity);
    }

    private ChangeRequestEntity decideOnSubmit(UUID id, Caller caller) {
        var entity = this.load(id);
        this.transition(entity, ChangeRequestState.SUBMITTED);
        entity.submittedAt = this.clock.instant();
        var riskClass = this.riskClassService.get(entity.riskClass);
        requireAgentMayPropose(riskClass, caller);
        // the approval covers exactly this content; checked again right before the execution
        entity.contentHash = this.handlerFor(entity.action).contentHash(ChangeRequestMapper.toInternalDto(entity));
        this.recordEvidence(entity);
        this.log(entity, ChangeRequestEventType.SUBMITTED, caller.name(), null);

        var rollbackRule = this.approvalFreeRollback(entity);
        if (rollbackRule != null) {
            this.approveByRule(entity, rollbackRule, null, null);
            entity.executedOnBehalfOf = entity.requesterSubject;
            entity = this.repository.save(entity);
            this.publish(entity, ChangeRequestEventType.SUBMITTED);
            this.publish(entity, ChangeRequestEventType.AUTO_APPROVED);
            return entity;
        }

        var evaluation = this.evaluate(ChangeRequestMapper.toDto(entity), riskClass);
        if (evaluation instanceof ApprovalEvaluation.AutoApprove autoApprove) {
            this.approveByRule(entity, autoApprove.approverRef(), autoApprove.reviewDueAt(), autoApprove.comment());
            entity.executedOnBehalfOf = entity.requesterSubject;
            entity = this.repository.save(entity);
            this.publish(entity, ChangeRequestEventType.SUBMITTED);
            this.publish(entity, ChangeRequestEventType.AUTO_APPROVED);
            return entity;
        }

        var reasons = evaluation instanceof ApprovalEvaluation.RequireHuman requireHuman
                ? nullToEmpty(requireHuman.reasons()) : List.<String>of();
        entity.requiredApprovals = Math.max(1, riskClass.requiredApprovals());
        entity.escalationReasons = new ArrayList<>(reasons);
        if (!reasons.isEmpty()) {
            this.log(entity, ChangeRequestEventType.ESCALATED, "system", String.join("; ", reasons));
        }
        entity = this.repository.save(entity);
        this.publish(entity, ChangeRequestEventType.SUBMITTED);
        if (!reasons.isEmpty()) {
            this.publish(entity, ChangeRequestEventType.ESCALATED);
        }
        return entity;
    }

    /** Adds what the SLM itself knows about the change; a failing lookup only means that this evidence is missing. */
    private void recordEvidence(ChangeRequestEntity entity) {
        try {
            var evidence = new ArrayList<>(entity.evidence);
            nullToEmpty(this.handlerFor(entity.action).evidence(ChangeRequestMapper.toDto(entity)))
                    .forEach(e -> evidence.add(e.withRecordedBy(RecordedBy.SLM)));
            entity.evidence = evidence;
        } catch (RuntimeException e) {
            LOG.warn("Evidence for change request [id='{}'] could not be determined ({})", entity.id,
                    e.getClass().getSimpleName());
        }
    }

    @Override
    public ChangeRequest propose(ChangeRequestCreateRequest request, Authentication requester) {
        return this.create(request, Caller.of(requester));
    }

    @Override
    public ChangeRequest withdraw(UUID changeRequestId, Authentication caller) {
        return this.withdraw(changeRequestId, Caller.of(caller));
    }

    public ChangeRequest withdraw(UUID id, Caller caller) {
        var entity = this.load(id);
        requireRequesterOrAdmin(entity, caller);
        this.transition(entity, ChangeRequestState.WITHDRAWN);
        entity.finishedAt = this.clock.instant();
        this.log(entity, ChangeRequestEventType.WITHDRAWN, caller.name(), null);
        entity = this.repository.save(entity);
        this.publish(entity, ChangeRequestEventType.WITHDRAWN);
        return ChangeRequestMapper.toDto(entity);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Decisions of persons

    public ChangeRequest approve(UUID id, DecisionRequest decision, Caller caller) {
        var entity = this.load(id);
        this.requireMayDecide(entity, caller);
        var comment = decision == null ? null : decision.comment();

        if (decision != null && decision.riskClass() != null && decision.riskClass() != entity.riskClass) {
            this.raiseRiskClass(entity, decision.riskClass(), caller);
            // the approver must also be allowed to approve the higher class
            this.requireMayDecide(entity, caller);
        }
        this.plannedHandlerFor(entity.action)
                .flatMap(handler -> handler.closedReason(ChangeRequestMapper.toInternalDto(entity)))
                .ifPresent(reason -> {
                    throw conflict(reason);
                });

        return this.addApproval(entity, comment, caller);
    }

    private ChangeRequest addApproval(ChangeRequestEntity entity, String comment, Caller caller) {
        entity.approvals.add(new Approval(ApproverType.HUMAN, caller.subject(), caller.name(), ApprovalDecision.APPROVED,
                comment, this.clock.instant()));
        this.log(entity, ChangeRequestEventType.APPROVAL_GIVEN, caller.name(), comment);

        var humanApprovals = entity.approvals.stream()
                .filter(a -> a.approverType() == ApproverType.HUMAN && a.decision() == ApprovalDecision.APPROVED)
                .map(Approval::approverRef).distinct().count();
        if (humanApprovals < entity.requiredApprovals) {
            entity = this.repository.save(entity);
            this.publish(entity, ChangeRequestEventType.APPROVAL_GIVEN);
            return ChangeRequestMapper.toDto(entity);
        }

        this.transition(entity, ChangeRequestState.APPROVED);
        entity.decidedAt = this.clock.instant();
        entity.approvalExpiresAt = this.approvalExpiry(entity, entity.decidedAt);
        entity.executedOnBehalfOf = caller.subject();
        this.log(entity, ChangeRequestEventType.APPROVED, caller.name(), null);
        entity = this.repository.save(entity);
        this.publish(entity, ChangeRequestEventType.APPROVED);
        return this.executeIfConfigured(entity, caller);
    }

    public ChangeRequest reject(UUID id, DecisionRequest decision, Caller caller) {
        var entity = this.load(id);
        this.requireMayDecide(entity, caller);
        var comment = decision == null ? null : decision.comment();
        entity.approvals.add(new Approval(ApproverType.HUMAN, caller.subject(), caller.name(), ApprovalDecision.REJECTED,
                comment, this.clock.instant()));
        this.transition(entity, ChangeRequestState.REJECTED);
        entity.decidedAt = this.clock.instant();
        entity.finishedAt = entity.decidedAt;
        this.log(entity, ChangeRequestEventType.REJECTED, caller.name(), comment);
        entity = this.repository.save(entity);
        this.publish(entity, ChangeRequestEventType.REJECTED);
        return ChangeRequestMapper.toDto(entity);
    }

    /** Review of an automatically approved change: confirmed by a person who may approve its risk class. */
    public ChangeRequest confirmReview(UUID id, String comment, Caller caller) {
        var entity = this.load(id);
        // first whether the caller may see it at all: never reveal the state of foreign change requests
        this.requireReadAccess(entity, caller);
        if (entity.reviewStatus != ReviewStatus.PENDING) {
            throw conflict("Change request [" + id + "] has no pending review");
        }
        // an emergency change is reviewed by another administrator, other changes by another approver of the class
        var mayReview = entity.type == ChangeRequestType.EMERGENCY ? caller.isAdmin()
                : this.approverResolver.canApprove(entity.riskClass, caller.jwt());
        if (caller.isAgent() || caller.subject().equals(entity.requesterSubject) || !mayReview) {
            throw new AccessDeniedException("Only other persons who may approve risk class " + entity.riskClass
                    + " may review the change");
        }
        entity.reviewStatus = ReviewStatus.CONFIRMED;
        this.log(entity, ChangeRequestEventType.REVIEW_CONFIRMED, caller.name(), comment);
        entity = this.repository.save(entity);
        this.publish(entity, ChangeRequestEventType.REVIEW_CONFIRMED);
        return ChangeRequestMapper.toDto(entity);
    }

    /**
     * Marks the review of an automatically approved change as reverted, by the follow-up change request that rolls it
     * back (internal, e.g. after an overdue review).
     */
    public ChangeRequest markReviewReverted(UUID id, UUID revertingChangeRequestId) {
        var entity = this.load(id);
        entity.reviewStatus = ReviewStatus.REVERTED;
        this.log(entity, ChangeRequestEventType.REVIEW_REVERTED, "system",
                revertingChangeRequestId == null ? null : "Reverted by change request " + revertingChangeRequestId);
        entity = this.repository.save(entity);
        this.publish(entity, ChangeRequestEventType.REVIEW_REVERTED);
        return ChangeRequestMapper.toDto(entity);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Changes the SLM starts itself

    /**
     * Records an operation of the SLM itself (e.g. an automatic rollback) as executing change request. No approval of a
     * person and no execution: the rule that allows it is the approval, the caller starts the operation.
     */
    @Override
    public ChangeRequest recordStarted(SystemChange change) {
        if (change.action() == null || change.serviceInstanceId() == null || change.resourceId() == null) {
            throw badRequest("action, resource and service instance are required");
        }
        var now = this.clock.instant();
        var entity = new ChangeRequestEntity(UUID.randomUUID());
        entity.title = change.title();
        entity.description = change.relatedChangeRequestId() == null ? change.reason()
                : change.reason() + " (follows change request " + change.relatedChangeRequestId() + ")";
        entity.type = ChangeRequestType.SYSTEM;
        entity.action = change.action();
        entity.state = ChangeRequestState.DRAFT;
        entity.createdAt = now;
        entity.targetResourceId = change.resourceId();
        entity.targetServiceInstanceId = change.serviceInstanceId();
        entity.affectedResourceIds = ChangeRequestMapper.strings(List.of(change.resourceId()));
        entity.affectedServiceInstanceIds = ChangeRequestMapper.strings(List.of(change.serviceInstanceId()));
        entity.serviceOfferingId = change.serviceOfferingId();
        entity.fromVersionId = change.fromVersionId();
        entity.toVersionId = change.toVersionId();
        entity.resourceOwnerGroups = new ArrayList<>(nullToEmpty(change.ownerGroups()));
        entity.riskClass = this.changeControlService.getSettings().defaultRiskClass();
        entity.requesterSubject = change.actor();
        entity.requesterName = change.actor();
        entity.requesterType = RequesterType.SYSTEM;
        if (change.trigger() != null) {
            entity.triggerType = change.trigger().type();
            entity.triggerRef = change.trigger().ref();
        }
        entity.changes = new ArrayList<>(derivedChanges(entity, new ChangeRequestCreateRequest(null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null, null, null, null), java.util.Map.of()));
        entity.executedOnBehalfOf = change.onBehalfOf();
        entity.diffText = this.diffOf(entity);
        this.log(entity, ChangeRequestEventType.CREATED, change.actor(), change.reason());
        this.transition(entity, ChangeRequestState.SUBMITTED);
        entity.submittedAt = now;
        entity.approvals.add(new Approval(ApproverType.POLICY, change.approverRef(), change.approverRef(),
                ApprovalDecision.APPROVED, null, now));
        entity.requiredApprovals = 0;
        this.transition(entity, ChangeRequestState.APPROVED);
        entity.decidedAt = now;
        entity.reviewStatus = ReviewStatus.NOT_REQUIRED;
        this.log(entity, ChangeRequestEventType.AUTO_APPROVED, change.approverRef(), null);
        this.transition(entity, ChangeRequestState.EXECUTING);
        this.log(entity, ChangeRequestEventType.EXECUTING, change.actor(), change.onBehalfOf() == null ? null
                : "On behalf of " + change.onBehalfOf());
        entity = this.repository.save(entity);
        this.publish(entity, ChangeRequestEventType.CREATED);
        this.publish(entity, ChangeRequestEventType.AUTO_APPROVED);
        this.publish(entity, ChangeRequestEventType.EXECUTING);
        return ChangeRequestMapper.toDto(entity);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Execution

    /** Starts an approved change request (when it is not executed on approval). */
    public ChangeRequest execute(UUID id, Caller caller) {
        var entity = this.load(id);
        if (caller.isAgent()) {
            throw new AccessDeniedException("Agents cannot execute change requests");
        }
        if (!caller.isOperator() && !caller.isAdmin()) {
            throw new AccessDeniedException("Executing a change request needs the role slm-operator");
        }
        this.requireReadAccess(entity, caller);
        if (entity.state != ChangeRequestState.APPROVED) {
            throw conflict("Change request [" + id + "] is " + entity.state + ", only APPROVED can be executed");
        }
        return ChangeRequestMapper.toDto(this.runExecution(entity, caller));
    }

    /**
     * Emergency ("break glass"): an administrator executes a change at once without approval. The change request is
     * recorded with type EMERGENCY and announced like every other.
     */
    public ChangeRequest executeEmergency(ChangeRequestCreateRequest request, Caller caller) {
        if (!caller.isAdmin() || caller.isAgent()) {
            throw new AccessDeniedException("Only administrators may execute an emergency change");
        }
        if (request.description() == null || request.description().isBlank()) {
            throw badRequest("An emergency change needs a description (reason)");
        }
        var created = this.create(request, caller, ChangeRequestType.EMERGENCY);
        var entity = this.load(created.id());
        this.transition(entity, ChangeRequestState.SUBMITTED);
        entity.submittedAt = this.clock.instant();
        entity.contentHash = this.handlerFor(entity.action).contentHash(ChangeRequestMapper.toInternalDto(entity));
        // not an approval of a person: the emergency rule; another administrator reviews it afterwards
        entity.approvals.add(new Approval(ApproverType.POLICY, EMERGENCY_APPROVER_REF, caller.name(),
                ApprovalDecision.APPROVED, "Emergency change", this.clock.instant()));
        this.transition(entity, ChangeRequestState.APPROVED);
        entity.decidedAt = this.clock.instant();
        entity.reviewStatus = ReviewStatus.PENDING;
        entity.reviewDueAt = entity.decidedAt.plus(EMERGENCY_REVIEW_PERIOD);
        entity.executedOnBehalfOf = caller.subject();
        this.log(entity, ChangeRequestEventType.EMERGENCY_EXECUTED, caller.name(), request.description());
        entity = this.repository.save(entity);
        this.publish(entity, ChangeRequestEventType.EMERGENCY_EXECUTED);
        return ChangeRequestMapper.toDto(this.runExecution(entity, caller));
    }

    private ChangeRequest executeIfConfigured(ChangeRequestEntity entity, Caller caller) {
        if (!this.changeControlService.getSettings().executeOnApproval()) {
            return ChangeRequestMapper.toDto(entity);
        }
        return ChangeRequestMapper.toDto(this.runExecution(entity, caller));
    }

    private ChangeRequestEntity runExecution(ChangeRequestEntity entity, Caller caller) {
        var handler = this.handlerFor(entity.action);
        var expired = this.approvalExpired(entity);
        if (expired.isPresent()) {
            return this.failBeforeStart(entity, expired.get());
        }
        var revoked = this.approvalRevoked(entity);
        if (revoked.isPresent()) {
            return this.failBeforeStart(entity, revoked.get());
        }
        // fail closed: what was decided on must be verifiable and unchanged
        var currentHash = handler.contentHash(ChangeRequestMapper.toInternalDto(entity));
        if (entity.contentHash == null || currentHash == null) {
            return this.failBeforeStart(entity, "The content of the change cannot be verified (no content hash)");
        }
        if (!entity.contentHash.equals(currentHash)) {
            return this.failBeforeStart(entity, "The content changed after the decision (content hash differs), "
                    + "a new change request is needed");
        }
        // approved changes run as the SLM itself on behalf of the deciding person, never with a personal token
        if (this.systemAuthentication == null || this.systemAuthentication.get() == null) {
            return this.failBeforeStart(entity, "No system identity is configured to execute change requests");
        }

        this.transition(entity, ChangeRequestState.EXECUTING);
        this.log(entity, ChangeRequestEventType.EXECUTING, caller.name(), entity.executedOnBehalfOf == null ? null
                : "On behalf of " + entity.executedOnBehalfOf);
        entity = this.repository.save(entity);
        this.publish(entity, ChangeRequestEventType.EXECUTING);

        var dto = ChangeRequestMapper.toInternalDto(entity);
        var scope = executionScopeOf(entity);
        Authentication executor = this.systemAuthentication.get();
        ExecutionResult result;
        try {
            result = ChangeRequestExecutionScope.runAs(scope, () -> handler.execute(dto, executor));
        } catch (RuntimeException e) {
            var reload = this.load(entity.id);
            reload.state = ChangeRequestState.FAILED;
            reload.finishedAt = this.clock.instant();
            reload.executionDetail = ServiceChangeRequestActionHandler.describe(e);
            this.log(reload, ChangeRequestEventType.FAILED, "system", reload.executionDetail);
            reload = this.repository.save(reload);
            this.publish(reload, ChangeRequestEventType.FAILED);
            return reload;
        }

        // the job may already have ended (and completed the change request) in the meantime: retried on a fresh copy
        var id = entity.id;
        var started = this.retryOnConflict(() -> {
            var reload = this.load(id);
            if (reload.targetServiceInstanceId == null && result.serviceInstanceId() != null) {
                reload.targetServiceInstanceId = result.serviceInstanceId();
                reload.affectedServiceInstanceIds.add(result.serviceInstanceId().toString());
            }
            if (result.jobId() != null) {
                reload.jobIds.add(result.jobId());
            }
            this.log(reload, ChangeRequestEventType.JOB_STARTED, "system",
                    result.jobId() == null ? null : "Job " + result.jobId());
            return this.repository.save(reload);
        });
        this.publish(started, ChangeRequestEventType.JOB_STARTED);
        return started;
    }

    /**
     * Runs an update of a change request that loads the entity itself; again (at most three times) if another thread
     * saved the change request in between (version of the entity), e.g. the end of a job and the record of its start.
     */
    private <T> T retryOnConflict(Supplier<T> update) {
        for (int attempt = 1; ; attempt++) {
            try {
                return update.get();
            } catch (ObjectOptimisticLockingFailureException e) {
                if (attempt >= 3) {
                    throw e;
                }
                LOG.debug("Change request changed concurrently, attempt {} again", attempt + 1);
            }
        }
    }

    /** Reason if the approval was not executed within {@code approvalValidityHours}. */
    private Optional<String> approvalExpired(ChangeRequestEntity entity) {
        if (entity.approvalExpiresAt != null && this.clock.instant().isAfter(entity.approvalExpiresAt)) {
            return Optional.of("The approval expired at " + entity.approvalExpiresAt);
        }
        return Optional.empty();
    }

    /** Reason why the approvals of the change request no longer hold (see {@link ApprovalValidity}). */
    private Optional<String> approvalRevoked(ChangeRequestEntity entity) {
        if (this.approvalValidity == null) {
            return Optional.empty();
        }
        var dto = ChangeRequestMapper.toDto(entity);
        for (var validity : this.approvalValidity.orderedStream().toList()) {
            try {
                var reason = validity.revokedReason(dto);
                if (reason != null && reason.isPresent()) {
                    return reason;
                }
            } catch (RuntimeException e) {
                LOG.error("Approval validity check {} failed for change request [id='{}']",
                        validity.getClass().getSimpleName(), entity.id, e);
                return Optional.of("The approval could not be verified");
            }
        }
        return Optional.empty();
    }

    private ChangeRequestEntity failBeforeStart(ChangeRequestEntity entity, String reason) {
        this.transition(entity, ChangeRequestState.EXECUTING);
        entity.state = ChangeRequestState.FAILED;
        entity.finishedAt = this.clock.instant();
        entity.executionDetail = reason;
        this.log(entity, ChangeRequestEventType.FAILED, "system", reason);
        entity = this.repository.save(entity);
        this.publish(entity, ChangeRequestEventType.FAILED);
        return entity;
    }

    @Override
    public void note(UUID changeRequestId, ChangeRequestEventType type, String actor, String message) {
        this.repository.findById(changeRequestId).ifPresent(entity -> {
            this.log(entity, type, actor, message);
            this.repository.save(entity);
        });
    }

    /** Completion reported by an action handler that runs longer than one job (e.g. a rollout). */
    @Override
    public void complete(UUID changeRequestId, boolean succeeded, String detail) {
        var entity = this.load(changeRequestId);
        if (entity.state != ChangeRequestState.EXECUTING) {
            LOG.warn("Change request [id='{}'] is {}, completion ignored", changeRequestId, entity.state);
            return;
        }
        this.finish(entity, succeeded, detail);
    }

    /** Completes the executing change request of a finished deploy / update / undeploy. */
    @EventListener
    public void onServiceOperationFinished(ServiceOperationFinishedEvent event) {
        // Only the jobs of a change request complete it: matched by the change request id the job carries, else by the
        // id of its ansible job. A job outside a change request (manual, emergency without change request, a job that
        // was already running) never completes one, even on the same instance (e.g. while the job of the change
        // request waits for the production window).
        Optional<ChangeRequestEntity> match = Optional.empty();
        if (event.getChangeRequestId() != null) {
            match = this.repository.findById(event.getChangeRequestId());
        }
        if (match.isEmpty() && event.getAnsibleJobId() != null) {
            match = this.repository.findByJobId(event.getAnsibleJobId());
        }
        if (match.isEmpty() || match.get().state != ChangeRequestState.EXECUTING) {
            return;
        }
        if (match.get().action == ChangeRequestAction.ROLLOUT) {
            return;   // completed by its handler
        }
        // the start of the job may be recorded concurrently (job ended before its id was saved): on a fresh copy
        var matched = match.get();
        var id = matched.id;
        var first = new boolean[] {true};
        this.retryOnConflict(() -> {
            var entity = first[0] ? matched : this.load(id);
            first[0] = false;
            if (entity.state != ChangeRequestState.EXECUTING) {
                return null;
            }
            if (event.getAnsibleJobId() != null) {
                entity.jobIds.add(event.getAnsibleJobId());
            }
            if (event.getFinishedAt() != null) {
                entity.finishedAt = event.getFinishedAt();
            }
            this.finish(entity, event.getSucceeded(), event.getSucceeded() ? null
                    : "Job " + event.getAnsibleJobId() + " failed");
            return null;
        });
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Watchdog of executions

    /** Change requests whose result looked lost at the last check; finished if it still looks so at the next. */
    private final Set<UUID> suspectedLost = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /**
     * Finishes executions whose result never arrives, e.g. because the service management restarted while the job ran
     * (running jobs are only known in memory) or the job event was lost. Asks the action handler of every change
     * request EXECUTING for longer than {@code grace}: a job that ended counts with its result, an execution without
     * running or known job fails; both only if the second check in a row says so (a result may be on its way). A job
     * that still runs (or waits for a production window) after {@code timeout} fails the change request. Change
     * requests whose handler does not tell (e.g. rollouts) are left alone.
     * The status of a {@link PlannedChangeActionHandler} counts at once, without grace and timeout.
     *
     * @return number of change requests finished
     */
    public synchronized int checkExecutions(java.time.Duration grace, java.time.Duration timeout) {
        if (this.systemAuthentication == null || this.systemAuthentication.get() == null) {
            return 0;
        }
        var executor = this.systemAuthentication.get();
        var now = this.clock.instant();
        var suspected = new java.util.HashSet<UUID>();
        var finished = 0;
        for (var entity : this.repository.findByState(ChangeRequestState.EXECUTING)) {
            var since = executingSince(entity);
            // the owner of a plan keeps its progress: its result counts at once and there is no timeout
            var isPlanned = this.plannedHandlerFor(entity.action).isPresent();
            if (!isPlanned && since.plus(grace).isAfter(now)) {
                continue;
            }
            Optional<ExecutionStatus> status;
            try {
                status = this.handlerFor(entity.action).executionStatus(ChangeRequestMapper.toInternalDto(entity),
                        executor);
            } catch (RuntimeException e) {
                LOG.warn("Status of the execution of change request [id='{}'] not available ({})", entity.id,
                        e.getClass().getSimpleName());
                continue;
            }
            if (status == null || status.isEmpty()) {
                continue;
            }
            var s = status.get();
            if (s.progress() == ExecutionStatus.Progress.RUNNING) {
                if (!isPlanned && timeout != null && !timeout.isZero() && since.plus(timeout).isBefore(now)) {
                    finished += this.finishFromWatchdog(entity.id, false, s.jobId(), "The execution did not finish"
                            + " within " + timeout + (s.jobId() == null ? "" : "; job " + s.jobId()
                            + " may still run, check the service instance")) ? 1 : 0;
                }
                continue;
            }
            var isCertain = isPlanned && s.progress() != ExecutionStatus.Progress.LOST;
            if (!isCertain && !this.suspectedLost.contains(entity.id)) {
                suspected.add(entity.id);   // confirmed at the next check
                continue;
            }
            var succeeded = s.progress() == ExecutionStatus.Progress.SUCCEEDED;
            var detail = s.progress() == ExecutionStatus.Progress.LOST
                    ? "The result of the execution was lost: " + s.detail() : s.detail();
            finished += this.finishFromWatchdog(entity.id, succeeded, s.jobId(), detail) ? 1 : 0;
        }
        this.suspectedLost.clear();
        this.suspectedLost.addAll(suspected);
        return finished;
    }

    /** Plans that looked closed at the last check; their change requests are withdrawn if they still do at the next. */
    private final Set<UUID> suspectedClosed = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** Ended change requests whose plan could not be ended yet, with the reason. In memory only. */
    private final java.util.Map<UUID, String> plansToEnd = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * Withdraws the open change requests of plans that were canceled (or are gone) at two checks in a row, and ends
     * the plans of ended change requests that could not be reached before.
     *
     * @return number of change requests withdrawn
     */
    public synchronized int checkPlannedChanges() {
        for (var toEnd : java.util.Map.copyOf(this.plansToEnd).entrySet()) {
            this.repository.findById(toEnd.getKey()).ifPresentOrElse(entity -> this.endPlan(entity, toEnd.getValue()),
                    () -> this.plansToEnd.remove(toEnd.getKey()));
        }
        var suspected = new java.util.HashSet<UUID>();
        var withdrawn = 0;
        for (var candidate : this.repository.findByStateInOrderByCreatedAtDesc(BEFORE_EXECUTION)) {
            var handler = this.plannedHandlerFor(candidate.action);
            if (handler.isEmpty()) {
                continue;
            }
            Optional<String> closed;
            try {
                closed = handler.get().closedReason(ChangeRequestMapper.toInternalDto(candidate));
            } catch (RuntimeException e) {
                LOG.warn("Plan of change request [id='{}'] not available ({})", candidate.id,
                        e.getClass().getSimpleName());
                continue;
            }
            if (closed.isEmpty()) {
                continue;
            }
            if (!this.suspectedClosed.contains(candidate.id)) {
                suspected.add(candidate.id);
                continue;
            }
            var reason = closed.get();
            withdrawn += this.retryOnConflict(() -> {
                var entity = this.load(candidate.id);
                if (!BEFORE_EXECUTION.contains(entity.state)) {
                    return 0;
                }
                this.transition(entity, ChangeRequestState.WITHDRAWN);
                entity.finishedAt = this.clock.instant();
                entity.executionDetail = reason;
                this.log(entity, ChangeRequestEventType.WITHDRAWN, "system", reason);
                this.publish(this.repository.save(entity), ChangeRequestEventType.WITHDRAWN);
                return 1;
            });
        }
        this.suspectedClosed.clear();
        this.suspectedClosed.addAll(suspected);
        return withdrawn;
    }

    /** Tells the owner of the plan that nothing of it may start any more; tried again later if it does not answer. */
    private void endPlan(ChangeRequestEntity entity, String reason) {
        var handler = this.plannedHandlerFor(entity.action);
        if (handler.isEmpty()) {
            return;
        }
        try {
            handler.get().ended(ChangeRequestMapper.toInternalDto(entity), reason);
            this.plansToEnd.remove(entity.id);
        } catch (RuntimeException e) {
            if (e instanceof ResponseStatusException refused && refused.getStatusCode() == HttpStatus.CONFLICT
                    && this.plansToEnd.remove(entity.id) != null) {
                return;   // refused twice: the plan does not wait for the change request any more
            }
            LOG.warn("Plan of change request [id='{}'] could not be ended ({}), next attempt later", entity.id,
                    e.getClass().getSimpleName());
            this.plansToEnd.put(entity.id, reason);
        }
    }

    /** Whether the resource management may start jobs of a plan with this change request right now. */
    public ResourceChangeApproval resourceChangeApproval(UUID changeRequestId) {
        return this.retryOnConflict(() -> {
            var entity = this.repository.findById(changeRequestId)
                    .filter(e -> ResourceChangeActionHandler.isPlanOfResources(e.action)
                            && e.state == ChangeRequestState.EXECUTING).orElse(null);
            if (entity == null) {
                return new ResourceChangeApproval(changeRequestId, null, null, false, false);
            }
            // the approval was used in time when the execution started; from then on only a revoked one stops the rest
            var revoked = this.approvalRevoked(entity);
            if (revoked.isPresent()) {
                LOG.info("Change request [id='{}']: approval no longer holds ({})", entity.id, revoked.get());
                this.finish(entity, false, revoked.get());
                return new ResourceChangeApproval(changeRequestId, null, null, false, false);
            }
            return new ResourceChangeApproval(changeRequestId, entity.targetRef, entity.contentHash, true,
                    entity.type == ChangeRequestType.EMERGENCY);
        });
    }

    private boolean finishFromWatchdog(UUID id, boolean succeeded, String jobId, String detail) {
        return this.retryOnConflict(() -> {
            var entity = this.load(id);
            if (entity.state != ChangeRequestState.EXECUTING) {
                return false;
            }
            if (jobId != null) {
                entity.jobIds.add(jobId);
            }
            LOG.warn("Change request [id='{}'] finished by the execution watchdog: {}", id, detail);
            this.finish(entity, succeeded, detail);
            return true;
        });
    }

    /**
     * Marks emergency changes and local changes of devices whose review is overdue ({@code reviewDueAt} passed, review
     * still pending): once per change request, logged as REVIEW_OVERDUE and announced, so that the reviewers are
     * reminded. Reviews of automatic approvals are enforced by the approving policy (e.g. it lowers its autonomy).
     *
     * @return number of change requests marked
     */
    public synchronized int markOverdueReviews() {
        var now = this.clock.instant();
        var marked = 0;
        for (var candidate : this.repository.findByReviewStatusAndReviewDueAtBefore(ReviewStatus.PENDING, now)) {
            if (!isReviewedWithoutPolicy(candidate) || hasLogEntry(candidate, ChangeRequestEventType.REVIEW_OVERDUE)) {
                continue;
            }
            var id = candidate.id;
            var updated = this.retryOnConflict(() -> {
                var entity = this.load(id);
                if (entity.reviewStatus != ReviewStatus.PENDING
                        || hasLogEntry(entity, ChangeRequestEventType.REVIEW_OVERDUE)) {
                    return null;
                }
                this.log(entity, ChangeRequestEventType.REVIEW_OVERDUE, "system",
                        "The review was due at " + entity.reviewDueAt);
                return this.repository.save(entity);
            });
            if (updated != null) {
                LOG.warn("Review of change request [id='{}'] is overdue (due {})", id, updated.reviewDueAt);
                this.publish(updated, ChangeRequestEventType.REVIEW_OVERDUE);
                marked++;
            }
        }
        return marked;
    }

    /** Changes whose overdue review no autonomy policy takes care of. */
    private static boolean isReviewedWithoutPolicy(ChangeRequestEntity entity) {
        return entity.type == ChangeRequestType.EMERGENCY || entity.action == ChangeRequestAction.LOCAL_CHANGE;
    }

    private static boolean hasLogEntry(ChangeRequestEntity entity, ChangeRequestEventType type) {
        return entity.log.stream().anyMatch(entry -> entry.type() == type);
    }

    /** When the execution started: the last EXECUTING entry of the log, else the decision. */
    private static Instant executingSince(ChangeRequestEntity entity) {
        Instant since = null;
        for (var entry : entity.log) {
            if (entry.type() == ChangeRequestEventType.EXECUTING && entry.occurredAt() != null) {
                since = entry.occurredAt();
            }
        }
        if (since != null) {
            return since;
        }
        return entity.decidedAt != null ? entity.decidedAt : entity.createdAt;
    }

    private void finish(ChangeRequestEntity entity, boolean succeeded, String detail) {
        entity.state = succeeded ? ChangeRequestState.SUCCEEDED : ChangeRequestState.FAILED;
        if (entity.finishedAt == null) {
            entity.finishedAt = this.clock.instant();
        }
        if (detail != null) {
            entity.executionDetail = detail;
        }
        var type = succeeded ? ChangeRequestEventType.SUCCEEDED : ChangeRequestEventType.FAILED;
        this.log(entity, type, "system", entity.executionDetail);
        entity = this.repository.save(entity);
        this.publish(entity, type);
        LOG.info("Change request [id='{}'] {}", entity.id, entity.state);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Rollback without approval, action handlers, expiry

    /**
     * The rule that approves a rollback without a person, or null if it needs an approval. A rollback is a single
     * ROLLBACK, or a change request whose action handler names its {@link ChangeRequestActionHandler#rollbackTargets
     * rollback targets} (e.g. a rollout back to a version or to the previous versions).
     */
    private String approvalFreeRollback(ChangeRequestEntity entity) {
        if (entity.action == ChangeRequestAction.ROLLBACK) {
            if (entity.requesterType == RequesterType.SYSTEM) {
                return ROLLBACK_APPROVER_REF + ":system";   // the SLM itself (e.g. after a failed post-deployment check)
            }
            if (entity.targetServiceInstanceId == null || entity.toVersionId == null) {
                return null;
            }
            return this.approvalFreeRollbackTo(entity, List.of(new ChangeRequestActionHandler.RollbackTarget(
                    entity.targetServiceInstanceId, entity.serviceOfferingId, entity.toVersionId)));
        }
        var targets = this.handlerFor(entity.action).rollbackTargets(ChangeRequestMapper.toInternalDto(entity));
        if (targets == null || targets.isEmpty()) {
            return null;
        }
        return entity.requesterType == RequesterType.SYSTEM ? ROLLBACK_APPROVER_REF + ":system"
                : this.approvalFreeRollbackTo(entity, targets);
    }

    /**
     * Rule A3 for every target: persons may go back without approval to any version that already ran on the instance
     * (with the same content); agents only to the directly previous version and at most {@code agentRollbacksPerDay}
     * times per instance and 24 hours. Every target has to meet it, otherwise a person decides. The targets have to be
     * exactly the affected service instances of the change request: a list that leaves one out exempts nothing.
     */
    private String approvalFreeRollbackTo(ChangeRequestEntity entity,
                                          List<ChangeRequestActionHandler.RollbackTarget> targets) {
        var history = this.versionHistory == null ? null : this.versionHistory.getIfAvailable();
        if (history == null || targets.stream().anyMatch(java.util.Objects::isNull)) {
            return null;
        }
        var affected = new java.util.HashSet<>(ChangeRequestMapper.uuids(entity.affectedServiceInstanceIds));
        if (entity.targetServiceInstanceId != null) {
            affected.add(entity.targetServiceInstanceId);
        }
        var named = targets.stream().map(ChangeRequestActionHandler.RollbackTarget::serviceInstanceId)
                .collect(java.util.stream.Collectors.toSet());
        if (!named.equals(affected)) {
            LOG.warn("Change request [id='{}']: rollback targets {} differ from the affected service instances {}, "
                    + "a person decides", entity.id, named, affected);
            return null;
        }
        var allDirectlyPrevious = true;
        for (var target : targets) {
            if (target.serviceInstanceId() == null || target.serviceOfferingVersionId() == null) {
                return null;
            }
            var ranBefore = history.versionsRunBefore(target.serviceInstanceId());
            var ran = ranBefore.stream()
                    .filter(v -> target.serviceOfferingVersionId().equals(v.serviceOfferingVersionId())).findFirst();
            // "ran before" counts only for the same content: a version that was changed since then is new content
            if (ran.isEmpty() || !this.sameContentAsWhenItRan(target, ran.get())) {
                return null;
            }
            allDirectlyPrevious &= ran.get().directlyPrevious();
        }
        if (entity.requesterType == RequesterType.HUMAN) {
            return ROLLBACK_APPROVER_REF + ":version-ran-before";
        }
        if (!allDirectlyPrevious) {
            return null;
        }
        var instances = targets.stream().map(ChangeRequestActionHandler.RollbackTarget::serviceInstanceId).toList();
        return this.withinAgentRollbackLimit(entity, instances) ? ROLLBACK_APPROVER_REF + ":previous-version" : null;
    }

    private boolean sameContentAsWhenItRan(ChangeRequestActionHandler.RollbackTarget target,
                                           ServiceInstanceVersionHistory.RanVersion ran) {
        var hashes = this.versionContentHash == null ? null : this.versionContentHash.getIfAvailable();
        if (hashes == null || ran.contentHash() == null) {
            return false;   // content cannot be compared: a person decides
        }
        return hashes.hashOf(target.serviceOfferingId(), target.serviceOfferingVersionId())
                .map(ran.contentHash()::equals).orElse(false);
    }

    /** Agents: at most agentRollbacksPerDay approval-free rollbacks per service instance and 24 hours. */
    private boolean withinAgentRollbackLimit(ChangeRequestEntity entity, List<UUID> instances) {
        var limit = this.changeControlService.getSettings().agentRollbacksPerDay();
        var since = this.clock.instant().minus(java.time.Duration.ofDays(1));
        var earlier = this.repository.findApprovalFreeAgentRollbacksSince(since).stream()
                .filter(c -> !c.id.equals(entity.id))
                .filter(c -> c.approvals.stream().anyMatch(a -> a.approverRef().startsWith(ROLLBACK_APPROVER_REF)))
                .toList();
        for (var instance : instances) {
            var used = earlier.stream().filter(c -> instance.equals(c.targetServiceInstanceId)
                    || c.affectedServiceInstanceIds.contains(instance.toString())).count();
            if (used >= limit) {
                return false;
            }
        }
        return true;
    }

    private ChangeRequestActionHandler handlerFor(ChangeRequestAction action) {
        return this.handlers.orderedStream().filter(h -> h.supports(action)).findFirst()
                .orElseThrow(() -> badRequest("Action " + action + " is not available"));
    }

    /** The validity counts from the decision, for a plan that starts later from its planned start. */
    private Instant approvalExpiry(ChangeRequestEntity entity, Instant decidedAt) {
        return this.approvalExpiry(this.plannedHandlerFor(entity.action)
                .flatMap(handler -> handler.plannedStart(ChangeRequestMapper.toInternalDto(entity)))
                .filter(start -> start.isAfter(decidedAt)).orElse(decidedAt));
    }

    private Instant approvalExpiry(Instant decidedAt) {
        var hours = this.changeControlService.getSettings().approvalValidityHours();
        return hours <= 0 ? null : decidedAt.plus(java.time.Duration.ofHours(hours));
    }

    private static List<UUID> affectedResources(ChangeRequestEntity entity) {
        var ids = new ArrayList<>(ChangeRequestMapper.uuids(entity.affectedResourceIds));
        if (entity.targetResourceId != null && !ids.contains(entity.targetResourceId)) {
            ids.add(0, entity.targetResourceId);
        }
        return ids;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Reading

    public ChangeRequest get(UUID id, Caller caller) {
        var entity = this.load(id);
        this.requireReadAccess(entity, caller);
        return ChangeRequestMapper.toDto(entity);
    }

    /**
     * The change requests the caller may see (requested by them or on a resource they may read), newest first.
     * {@code awaitingMyDecision}: only submitted ones the caller may approve and has not decided on yet.
     */
    public List<ChangeRequest> list(Caller caller, Set<ChangeRequestState> states, UUID targetId,
                                    boolean awaitingMyDecision, boolean includeArchived) {
        return this.list(caller, states, targetId, awaitingMyDecision, includeArchived, 0, Integer.MAX_VALUE).items();
    }

    /** One page of the visible change requests and how many there are in all. */
    public record Page(List<ChangeRequest> items, long total) {
    }

    /** Largest page size of {@link #list(Caller, Set, UUID, boolean, boolean, int, int)}. */
    static final int MAX_PAGE_SIZE = 500;

    /**
     * Like {@link #list(Caller, Set, UUID, boolean, boolean)}, one page of it ({@code page} from 0). State and archive
     * flag are filtered in the database; target, decision and access on what remains.
     */
    public Page list(Caller caller, Set<ChangeRequestState> states, UUID targetId, boolean awaitingMyDecision,
                     boolean includeArchived, int page, int size) {
        if (page < 0 || size < 1) {
            throw badRequest("page must not be negative and size must be positive");
        }
        var stateFilter = states == null || states.isEmpty() ? ALL_STATES : states;
        var fromDatabase = includeArchived
                ? this.repository.findByStateInOrderByCreatedAtDesc(stateFilter)
                : this.repository.findByStateInAndArchivedFalseOrderByCreatedAtDesc(stateFilter);
        var visible = this.visible(caller, fromDatabase, targetId, awaitingMyDecision);
        var from = (long) page * size;
        var items = from >= visible.size() ? List.<ChangeRequestEntity>of()
                : visible.subList((int) from, (int) Math.min(visible.size(), from + size));
        return new Page(items.stream().map(ChangeRequestMapper::toDto).toList(), visible.size());
    }

    private List<ChangeRequestEntity> visible(Caller caller, List<ChangeRequestEntity> fromDatabase, UUID targetId,
                                              boolean awaitingMyDecision) {
        var candidates = fromDatabase.stream()
                .filter(c -> targetId == null || targetId.equals(c.targetResourceId)
                        || targetId.equals(c.targetServiceInstanceId)
                        || c.affectedResourceIds.contains(targetId.toString())
                        || c.affectedServiceInstanceIds.contains(targetId.toString()))
                .filter(c -> !awaitingMyDecision || this.awaitsDecisionOf(c, caller))
                .toList();
        if (caller.isAdmin()) {
            return candidates;
        }
        var readable = this.resourceAccess.readable(caller, candidates.stream()
                .flatMap(c -> affectedResources(c).stream()).filter(Objects::nonNull).distinct().toList());
        return candidates.stream()
                .filter(c -> caller.subject().equals(c.requesterSubject) || this.mayReadTargets(c, readable))
                .toList();
    }

    /** Archives (hides from the default list, never deletes) the change requests, e.g. when an environment is reset. */
    public int archive(Collection<UUID> ids, Caller caller) {
        requireAdminForArchive(caller);
        return this.archiveEntities(this.repository.findAllById(ids), caller);
    }

    /**
     * Selection of {@link #archiveByFilter}: only final change requests that are not archived yet and ended before
     * {@code before} (time of the end: finished, else decided, else created). Change requests whose review is still
     * pending (also when overdue) are left out, so that nobody misses it.
     *
     * @param states   only these final states; null or empty: all final ones
     * @param targetId only change requests that target or affect this resource or service instance
     */
    public record ArchiveFilter(Instant before, Set<ChangeRequestState> states, UUID targetId) {
    }

    /** Result of {@link #archiveByFilter}: the number of change requests that match, and how many were archived. */
    public record ArchiveResult(int matched, int archived) {
    }

    /**
     * Archives the final change requests that match {@code filter}, each with the same entry in the change log as
     * {@link #archive}. With {@code dryRun} nothing is changed and {@code archived} is 0.
     */
    public ArchiveResult archiveByFilter(ArchiveFilter filter, boolean dryRun, Caller caller) {
        requireAdminForArchive(caller);
        if (filter == null || filter.before() == null) {
            throw badRequest("before is required");
        }
        var states = filter.states() == null || filter.states().isEmpty()
                ? EnumSet.allOf(ChangeRequestState.class).stream().filter(ChangeRequestState::isFinal)
                        .collect(java.util.stream.Collectors.toSet())
                : filter.states();
        if (!states.stream().allMatch(ChangeRequestState::isFinal)) {
            throw badRequest("Only final change requests can be archived (REJECTED, WITHDRAWN, SUCCEEDED, FAILED)");
        }
        var targetId = filter.targetId();
        var matching = this.repository.findByStateInAndArchivedFalseOrderByCreatedAtDesc(states).stream()
                .filter(c -> endedAt(c).isBefore(filter.before()))
                .filter(c -> c.reviewStatus != ReviewStatus.PENDING)
                .filter(c -> targetId == null || targetId.equals(c.targetResourceId)
                        || targetId.equals(c.targetServiceInstanceId)
                        || c.affectedResourceIds.contains(targetId.toString())
                        || c.affectedServiceInstanceIds.contains(targetId.toString()))
                .toList();
        return new ArchiveResult(matching.size(), dryRun ? 0 : this.archiveEntities(matching, caller));
    }

    private static Instant endedAt(ChangeRequestEntity entity) {
        return entity.finishedAt != null ? entity.finishedAt
                : entity.decidedAt != null ? entity.decidedAt : entity.createdAt;
    }

    private static void requireAdminForArchive(Caller caller) {
        if (!caller.isAdmin()) {
            throw new AccessDeniedException("Only administrators may archive change requests");
        }
    }

    private int archiveEntities(Iterable<ChangeRequestEntity> entities, Caller caller) {
        var count = 0;
        for (var entity : entities) {
            if (!entity.archived) {
                entity.archived = true;
                this.log(entity, ChangeRequestEventType.RECORDED, caller.name(), "Archived");
                this.repository.save(entity);
                count++;
            }
        }
        return count;
    }

    @Override
    public Optional<ChangeRequest> findById(UUID changeRequestId) {
        return this.repository.findById(changeRequestId).map(ChangeRequestMapper::toDto);
    }

    @Override
    public List<ChangeRequest> findByTarget(UUID targetId, Set<ChangeRequestState> states, Instant createdSince) {
        return this.repository.findByTarget(targetId, states == null || states.isEmpty() ? ALL_STATES : states,
                        createdSince == null ? Instant.EPOCH : createdSince)
                .stream().map(ChangeRequestMapper::toDto).toList();
    }

    @Override
    public long countByTargetAndApproverTypeSince(UUID targetId, ApproverType approverType, Instant since) {
        return this.findByTarget(targetId, ALL_STATES, null).stream()
                .filter(c -> c.approvals().stream().anyMatch(a -> a.approverType() == approverType
                        && a.decision() == ApprovalDecision.APPROVED
                        && (since == null || !a.decidedAt().isBefore(since))))
                .count();
    }

    @Override
    public List<ChangeRequest> findDecidedSince(Instant since) {
        return this.repository.findDecidedSince(since).stream().map(ChangeRequestMapper::toDto).toList();
    }

    @Override
    public List<ChangeRequest> findPendingReviewsByTarget(UUID targetId) {
        var id = targetId.toString();
        return Stream.concat(this.repository.findByTargetAndReviewStatus(targetId, ReviewStatus.PENDING).stream(),
                        // rollouts name their targets only as affected; just the open reviews are loaded
                        this.repository.findWithoutSingleTargetByReviewStatus(ReviewStatus.PENDING).stream()
                                .filter(c -> c.affectedResourceIds.contains(id) || c.affectedServiceInstanceIds.contains(id)))
                .map(ChangeRequestMapper::toDto).toList();
    }

    @Override
    public List<ChangeRequest> findPendingReviewsDueBefore(Instant dueBefore) {
        return this.repository.findByReviewStatusAndReviewDueAtBefore(ReviewStatus.PENDING, dueBefore).stream()
                .map(ChangeRequestMapper::toDto).toList();
    }

    @Override
    public Optional<RiskClass> findRiskClass(int level) {
        return this.riskClassService.find(level);
    }

    @Override
    public Optional<ChangeRequest> findByJobId(String jobId) {
        return this.repository.findByJobId(jobId).map(ChangeRequestMapper::toDto);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Helpers

    private ApprovalEvaluation evaluate(ChangeRequest changeRequest, RiskClass riskClass) {
        for (var evaluator : this.evaluators.orderedStream().toList()) {
            ApprovalEvaluation result;
            try {
                result = evaluator.evaluate(changeRequest, riskClass);
            } catch (RuntimeException e) {
                LOG.error("Approval policy evaluator {} failed for change request [id='{}'] ({}), a person decides",
                        evaluator.getClass().getSimpleName(), changeRequest.id(), e.getClass().getSimpleName());
                return new ApprovalEvaluation.RequireHuman(List.of("Approval policy could not be evaluated"));
            }
            if (result != null && !(result instanceof ApprovalEvaluation.Abstain)) {
                return result;
            }
        }
        return new ApprovalEvaluation.RequireHuman(List.of());
    }

    private void approveByRule(ChangeRequestEntity entity, String approverRef, Instant reviewDueAt, String comment) {
        var now = this.clock.instant();
        entity.approvals.add(new Approval(ApproverType.POLICY, approverRef, approverRef, ApprovalDecision.APPROVED,
                comment, now));
        entity.requiredApprovals = 0;
        this.transition(entity, ChangeRequestState.APPROVED);
        entity.decidedAt = now;
        entity.approvalExpiresAt = this.approvalExpiry(entity, now);
        entity.reviewStatus = reviewDueAt == null ? ReviewStatus.NOT_REQUIRED : ReviewStatus.PENDING;
        entity.reviewDueAt = reviewDueAt;
        this.log(entity, ChangeRequestEventType.AUTO_APPROVED, approverRef,
                reviewDueAt == null ? null : "Review due at " + reviewDueAt);
    }

    private void raiseRiskClass(ChangeRequestEntity entity, int level, Caller caller) {
        if (level < entity.riskClass) {
            throw badRequest("The risk class can only be raised (" + entity.riskClass + " -> " + level + ")");
        }
        var riskClass = this.riskClassService.get(level);
        this.log(entity, ChangeRequestEventType.ESCALATED, caller.name(),
                "Risk class raised from " + entity.riskClass + " to " + level);
        entity.riskClass = level;
        entity.requiredApprovals = Math.max(1, riskClass.requiredApprovals());
        // approvals of the lower class do not count for the higher one
        entity.approvals.removeIf(a -> a.approverType() == ApproverType.HUMAN
                && a.decision() == ApprovalDecision.APPROVED);
        if (entity.requesterType == RequesterType.AGENT && !riskClass.agentsMayPropose()) {
            // agents may not drive changes of this class: a person has to propose it anew
            this.transition(entity, ChangeRequestState.REJECTED);
            entity.finishedAt = this.clock.instant();
            this.log(entity, ChangeRequestEventType.REJECTED, "system", "Risk class " + level + " is closed to agents");
            var saved = this.repository.save(entity);
            this.publish(saved, ChangeRequestEventType.REJECTED);
            throw conflict("Risk class " + level + " is closed to agents, the change request was rejected");
        }
    }

    private void requireMayDecide(ChangeRequestEntity entity, Caller caller) {
        if (caller.isAgent()) {
            throw new AccessDeniedException("Agents cannot approve or reject change requests");
        }
        // first whether the caller may see it at all: never reveal the state of foreign change requests
        this.requireReadAccess(entity, caller);
        if (entity.state != ChangeRequestState.SUBMITTED) {
            throw conflict("Change request [" + entity.id + "] is " + entity.state + ", only SUBMITTED can be decided");
        }
        if (caller.subject().equals(entity.requesterSubject)) {
            throw new AccessDeniedException("Nobody may decide on their own change request");
        }
        if (entity.approvals.stream().anyMatch(a -> a.approverType() == ApproverType.HUMAN
                && caller.subject().equals(a.approverRef()))) {
            throw conflict("You already decided on change request [" + entity.id + "]");
        }
        if (!this.approverResolver.canApprove(entity.riskClass, caller.jwt())) {
            throw new AccessDeniedException("You may not approve changes of risk class " + entity.riskClass);
        }
    }

    private boolean awaitsDecisionOf(ChangeRequestEntity entity, Caller caller) {
        return entity.state == ChangeRequestState.SUBMITTED
                && !caller.isAgent()
                && !caller.subject().equals(entity.requesterSubject)
                && entity.approvals.stream().noneMatch(a -> caller.subject().equals(a.approverRef()))
                && this.approverResolver.canApprove(entity.riskClass, caller.jwt());
    }

    private void requireReadAccess(ChangeRequestEntity entity, Caller caller) {
        if (caller.isAdmin() || caller.subject().equals(entity.requesterSubject)) {
            return;
        }
        var mayRead = entity.targetResourceId != null ? this.resourceAccess.mayRead(caller, entity.targetResourceId)
                : this.mayReadTargets(entity, this.resourceAccess.readable(caller, affectedResources(entity)));
        if (!mayRead) {
            // not found instead of forbidden: do not reveal change requests of foreign resources
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Change request [" + entity.id + "] not found");
        }
    }

    /**
     * Whether the caller may read the targets of the change request: its target resource, or for a change of several
     * targets without a single one (e.g. a rollout) every affected resource.
     */
    private boolean mayReadTargets(ChangeRequestEntity entity, Set<UUID> readable) {
        if (entity.targetResourceId != null) {
            return readable.contains(entity.targetResourceId);
        }
        var resources = affectedResources(entity);
        return !resources.isEmpty() && readable.containsAll(resources);
    }

    private void requireRequesterOrAdmin(ChangeRequestEntity entity, Caller caller) {
        if (!caller.subject().equals(entity.requesterSubject) && !caller.isAdmin()) {
            // 404 for change requests the caller cannot see, 403 only for those it can
            this.requireReadAccess(entity, caller);
            throw new AccessDeniedException("Only the requester or an administrator may do this");
        }
    }

    private static void requireAgentMayPropose(RiskClass riskClass, Caller caller) {
        if (caller.isAgent() && !riskClass.agentsMayPropose()) {
            throw new AccessDeniedException("Agents may not propose changes of risk class " + riskClass.level()
                    + " (" + riskClass.name() + ")");
        }
    }

    private void transition(ChangeRequestEntity entity, ChangeRequestState next) {
        if (!entity.state.canTransitionTo(next)) {
            throw conflict("Change request [" + entity.id + "] cannot go from " + entity.state + " to " + next);
        }
        entity.state = next;
    }

    private ChangeRequestEntity load(UUID id) {
        return this.repository.findById(id).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Change request [" + id + "] not found"));
    }

    private void log(ChangeRequestEntity entity, ChangeRequestEventType type, String actor, String message) {
        entity.log.add(new ChangeRequestLogEntry(this.clock.instant(), type, actor, message));
    }

    private void publish(ChangeRequestEntity entity, ChangeRequestEventType type) {
        try {
            this.eventPublisher.publishEvent(new ChangeRequestEvent(entity.id, type, entity.state, entity.title,
                    entity.riskClass, entity.requesterType, entity.targetResourceId, entity.targetServiceInstanceId,
                    this.clock.instant()));
        } catch (RuntimeException e) {
            LOG.error("Listener of change request event {} [id='{}'] failed ({})", type, entity.id,
                    e.getClass().getSimpleName());
        }
        if (type == ChangeRequestEventType.REJECTED || type == ChangeRequestEventType.WITHDRAWN
                || type == ChangeRequestEventType.FAILED) {
            this.endPlan(entity, "Change request " + type.name().toLowerCase(java.util.Locale.ROOT)
                    + (entity.executionDetail == null ? "" : ": " + entity.executionDetail));
        }
    }

    private Optional<PlannedChangeActionHandler> plannedHandlerFor(ChangeRequestAction action) {
        return this.handlers.orderedStream().filter(handler -> handler.supports(action)).findFirst()
                .filter(PlannedChangeActionHandler.class::isInstance).map(PlannedChangeActionHandler.class::cast);
    }

    private static ChangeRequestExecutionScope.Execution executionScopeOf(ChangeRequestEntity entity) {
        return new ChangeRequestExecutionScope.Execution(entity.id, entity.type,
                new java.util.HashSet<>(affectedResources(entity)),
                new java.util.HashSet<>(ChangeRequestMapper.uuids(entity.affectedServiceInstanceIds)),
                entity.executedOnBehalfOf, entity.action,
                entity.action == ChangeRequestAction.ROLLOUT ? null : entity.toVersionId,
                requestedViaOf(entity));
    }

    /**
     * The client the change request came through (azp of the requester's token, see create), for the jobs of its
     * execution; null if none is known. The channel the client names itself is not used: it is not verified.
     */
    static String requestedViaOf(ChangeRequestEntity entity) {
        return entity.requestedViaClientId == null || entity.requestedViaClientId.isBlank()
                ? null : entity.requestedViaClientId;
    }

    @Override
    public Optional<ChangeRequestExecutionScope.Execution> executionOf(UUID changeRequestId) {
        var executing = this.repository.findById(changeRequestId)
                .filter(entity -> entity.state == ChangeRequestState.EXECUTING);
        if (executing.isEmpty()) {
            return Optional.empty();
        }
        var entity = executing.get();
        // e.g. a job held back until a window opens: it must not start once the approval no longer holds, and the
        // change request ends here instead of depending on what the caller does with "empty"
        var revoked = this.approvalExpired(entity).or(() -> this.approvalRevoked(entity));
        if (revoked.isPresent()) {
            LOG.info("Change request [id='{}']: approval no longer holds ({})", entity.id, revoked.get());
            this.finish(entity, false, revoked.get());
            return Optional.empty();
        }
        return Optional.of(executionScopeOf(entity));
    }

    static ChangeRequestAction actionOf(ServiceOperationType operationType) {
        return switch (operationType) {
            case DEPLOY -> ChangeRequestAction.DEPLOY;
            case UPDATE -> ChangeRequestAction.UPDATE;
            case UNDEPLOY -> ChangeRequestAction.UNDEPLOY;
            case ROLLBACK -> ChangeRequestAction.ROLLBACK;
        };
    }

    /** The changes the service sees itself: version change and the option values that are set. */
    /** Diff the handler builds for the change request; a failure only leaves the diff empty. */
    private String diffOf(ChangeRequestEntity entity) {
        try {
            return this.handlerFor(entity.action).diff(ChangeRequestMapper.toInternalDto(entity));
        } catch (RuntimeException e) {
            LOG.warn("Diff of change request [id='{}'] could not be built: {}", entity.id, e.getMessage());
            return null;
        }
    }

    static List<Change> maskSecrets(List<Change> changes, List<String> secretOptionIds) {
        if (secretOptionIds == null || secretOptionIds.isEmpty()) {
            return changes;
        }
        return changes.stream()
                .map(c -> c.key() != null && c.key().startsWith(Change.KEY_OPTION_PREFIX)
                        && secretOptionIds.contains(c.key().substring(Change.KEY_OPTION_PREFIX.length()))
                        ? new Change(c.key(), c.oldValue() == null ? null : ChangeRequestMapper.MASK,
                                c.newValue() == null ? null : ChangeRequestMapper.MASK, c.recordedBy())
                        : c)
                .toList();
    }

    /** @param currentOptionValues option values on the target now, by option id (the old values) */
    static List<Change> derivedChanges(ChangeRequestEntity entity, ChangeRequestCreateRequest request,
                                       java.util.Map<String, String> currentOptionValues) {
        var derived = new ArrayList<Change>();
        if (entity.toVersionId != null && !entity.toVersionId.equals(entity.fromVersionId)) {
            derived.add(new Change(Change.KEY_VERSION, entity.fromVersionId == null ? null
                    : entity.fromVersionId.toString(), entity.toVersionId.toString(), RecordedBy.SLM));
        }
        for (var option : nullToEmpty(request.serviceOptionValues())) {
            if (option.serviceOptionId() != null) {
                derived.add(new Change(Change.KEY_OPTION_PREFIX + option.serviceOptionId(),
                        currentOptionValues.get(option.serviceOptionId()),
                        option.value() == null ? null : String.valueOf(option.value()), RecordedBy.SLM));
            }
        }
        return derived;
    }

    /** Derived changes win; declared changes with the same key are dropped, other declared ones are kept. */
    static List<Change> mergeChanges(List<Change> derived, List<Change> declared) {
        var result = new ArrayList<>(derived);
        var derivedKeys = derived.stream().map(Change::key).collect(java.util.stream.Collectors.toSet());
        for (var change : nullToEmpty(declared)) {
            if (change.key() != null && !derivedKeys.contains(change.key())) {
                result.add(change.withRecordedBy(RecordedBy.REQUESTER));
            }
        }
        return result;
    }

    private static <T> List<T> nullToEmpty(List<T> list) {
        return list == null ? List.of() : list;
    }

    private static ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }
}
