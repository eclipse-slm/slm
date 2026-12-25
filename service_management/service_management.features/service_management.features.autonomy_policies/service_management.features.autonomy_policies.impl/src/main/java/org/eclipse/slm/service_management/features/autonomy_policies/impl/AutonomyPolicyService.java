package org.eclipse.slm.service_management.features.autonomy_policies.impl;

import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyAuditAction;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyAuditEntry;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyDecision;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyEvaluation;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyLevel;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyLevelState;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicy;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicySpec;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicyStatus;
import org.eclipse.slm.service_management.features.autonomy_policies.api.ChangeProposal;
import org.eclipse.slm.service_management.features.autonomy_policies.api.ChangeRequestHistory;
import org.eclipse.slm.service_management.features.autonomy_policies.api.OverdueReviewAction;
import org.eclipse.slm.service_management.features.autonomy_policies.api.exceptions.AutonomyPolicyConflictException;
import org.eclipse.slm.service_management.features.autonomy_policies.api.exceptions.AutonomyPolicyForbiddenException;
import org.eclipse.slm.service_management.features.autonomy_policies.api.exceptions.AutonomyPolicyInvalidException;
import org.eclipse.slm.service_management.features.autonomy_policies.api.exceptions.AutonomyPolicyNotFoundException;
import org.eclipse.slm.service_management.features.autonomy_policies.impl.AutonomyNotifier.AutonomyNotification;
import org.eclipse.slm.service_management.features.autonomy_policies.impl.persistence.AutonomyAuditEntity;
import org.eclipse.slm.service_management.features.autonomy_policies.impl.persistence.AutonomyAuditJpaRepository;
import org.eclipse.slm.service_management.features.autonomy_policies.impl.persistence.AutonomyLevelEntity;
import org.eclipse.slm.service_management.features.autonomy_policies.impl.persistence.AutonomyLevelJpaRepository;
import org.eclipse.slm.service_management.features.autonomy_policies.impl.persistence.AutonomyPolicyVersionEntity;
import org.eclipse.slm.service_management.features.autonomy_policies.impl.persistence.AutonomyPolicyVersionJpaRepository;
import org.eclipse.slm.service_management.features.change_requests.api.Change;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ServiceInstanceTargets;
import org.eclipse.slm.service_management.features.change_requests.api.spi.VersionContentHash;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Autonomy policies: versioned envelopes within which change requests are approved automatically, the autonomy level
 * per policy (kill switch), the review of automatic approvals and the audit log.
 */
@Service
public class AutonomyPolicyService {

    private static final Logger LOG = LoggerFactory.getLogger(AutonomyPolicyService.class);

    private static final String ADMIN_ROLE = "slm-admin";

    /** Row of the global autonomy level in the level table; no policy has this id. */
    public static final UUID GLOBAL_LEVEL_ID = new UUID(0L, 0L);

    private final AutonomyPolicyVersionJpaRepository versions;
    private final AutonomyLevelJpaRepository levels;
    private final AutonomyAuditJpaRepository audit;
    private final ChangeRequestHistory changeRequestHistory;
    private final AutonomyNotifier notifier;
    private final CurrentActor actor;
    private final ObjectProvider<org.eclipse.slm.common.keycloak.config.KeycloakAdminClient> keycloakAdminClient;
    private final ObjectProvider<ServiceInstanceTargets> serviceInstanceTargets;
    private final ObjectProvider<VersionContentHash> versionContentHash;
    private final Clock clock;
    private final boolean requireDistinctApprover;
    private final Duration reviewReminderInterval;

    public AutonomyPolicyService(AutonomyPolicyVersionJpaRepository versions,
                                 AutonomyLevelJpaRepository levels,
                                 AutonomyAuditJpaRepository audit,
                                 ChangeRequestHistory changeRequestHistory,
                                 AutonomyNotifier notifier,
                                 CurrentActor actor,
                                 ObjectProvider<org.eclipse.slm.common.keycloak.config.KeycloakAdminClient> keycloakAdminClient,
                                 ObjectProvider<ServiceInstanceTargets> serviceInstanceTargets,
                                 ObjectProvider<VersionContentHash> versionContentHash,
                                 Optional<Clock> clock,
                                 @Value("${service-management.autonomy-policies.require-distinct-approver:true}")
                                 boolean requireDistinctApprover,
                                 @Value("${service-management.autonomy-policies.review-reminder-interval:PT24H}")
                                 Duration reviewReminderInterval) {
        this.versions = versions;
        this.levels = levels;
        this.audit = audit;
        this.changeRequestHistory = changeRequestHistory;
        this.notifier = notifier;
        this.actor = actor;
        this.keycloakAdminClient = keycloakAdminClient;
        this.serviceInstanceTargets = serviceInstanceTargets;
        this.versionContentHash = versionContentHash;
        this.clock = clock.orElse(Clock.systemUTC());
        this.requireDistinctApprover = requireDistinctApprover;
        this.reviewReminderInterval = reviewReminderInterval;
    }

    // ---------------------------------------------------------------- policies

    @Transactional(readOnly = true)
    public List<AutonomyPolicy> getLatestVersions() {
        return versions.findAll().stream()
                .collect(Collectors.groupingBy(AutonomyPolicyVersionEntity::getPolicyId,
                        Collectors.maxBy(Comparator.comparingInt(AutonomyPolicyVersionEntity::getVersion))))
                .values().stream()
                .flatMap(Optional::stream)
                .sorted(Comparator.comparing(AutonomyPolicyVersionEntity::getCreatedAt))
                .map(AutonomyPolicyService::toDto)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<AutonomyPolicy> getVersions(UUID policyId) {
        var result = versions.findByPolicyIdOrderByVersionAsc(policyId);
        if (result.isEmpty()) {
            throw notFound(policyId);
        }
        return result.stream().map(AutonomyPolicyService::toDto).toList();
    }

    @Transactional(readOnly = true)
    public AutonomyPolicy getVersion(UUID policyId, int version) {
        return toDto(findVersion(policyId, version));
    }

    @Transactional
    public AutonomyPolicy create(AutonomyPolicySpec spec) {
        requireNoAgent();
        PolicySpecValidator.validate(spec);
        var json = PolicyJson.toCanonicalJson(spec);
        var entity = new AutonomyPolicyVersionEntity(UUID.randomUUID(), 1, json, PolicyJson.sha256(json), actor.id());
        entity.setVersionContentHashesJson(PolicyJson.toJson(currentVersionHashes(spec)));
        versions.save(entity);
        levels.save(new AutonomyLevelEntity(entity.getPolicyId()));
        audit(entity.getPolicyId(), 1, AutonomyAuditAction.POLICY_CREATED, null, spec.name());
        return toDto(entity);
    }

    /** Updates the draft; if the latest version is not a draft, a new draft version is created. */
    @Transactional
    public AutonomyPolicy updateDraft(UUID policyId, AutonomyPolicySpec spec) {
        requireNoAgent();
        PolicySpecValidator.validate(spec);
        var latest = versions.findFirstByPolicyIdOrderByVersionDesc(policyId).orElseThrow(() -> notFound(policyId));
        var json = PolicyJson.toCanonicalJson(spec);
        var hash = PolicyJson.sha256(json);
        AutonomyPolicyVersionEntity draft;
        if (latest.getStatus() == AutonomyPolicyStatus.DRAFT) {
            latest.updateDraft(json, hash, actor.id());
            draft = latest;
        } else {
            draft = new AutonomyPolicyVersionEntity(policyId, latest.getVersion() + 1, json, hash, actor.id());
        }
        draft.setVersionContentHashesJson(PolicyJson.toJson(currentVersionHashes(spec)));
        versions.save(draft);
        audit(policyId, draft.getVersion(), AutonomyAuditAction.POLICY_UPDATED, null, null);
        return toDto(draft);
    }

    /**
     * Approves a draft. {@code expectedContentHash} is the hash of the draft the approver reviewed. Synchronized so that
     * two policies with overlapping scopes cannot be approved concurrently (one service management instance).
     */
    @Transactional
    public synchronized AutonomyPolicy approve(UUID policyId, int version, String expectedContentHash) {
        var draft = findVersion(policyId, version);
        requireMayDecideOn(PolicyJson.fromJson(draft.getSpecJson()), "approve this autonomy policy");
        if (draft.getStatus() != AutonomyPolicyStatus.DRAFT) {
            throw new AutonomyPolicyConflictException("Version " + version + " of policy " + policyId + " is "
                    + draft.getStatus() + ", only a draft can be approved");
        }
        if (expectedContentHash == null || !expectedContentHash.equals(draft.getContentHash())) {
            throw new AutonomyPolicyConflictException("Version " + version + " of policy " + policyId
                    + " has changed since it was reviewed (content hash " + draft.getContentHash() + ")");
        }
        var approver = actor.id();
        if (requireDistinctApprover && draft.getEditors().contains(approver)) {
            throw new AutonomyPolicyForbiddenException(
                    "Four-eyes principle: an author or editor of a policy version cannot approve it");
        }
        var spec = PolicyJson.fromJson(draft.getSpecJson());
        checkNoOverlap(policyId, spec);
        requireVersionsUnchangedSinceDraft(draft, spec);

        var now = now();
        versions.findByPolicyIdAndStatus(policyId, AutonomyPolicyStatus.APPROVED).ifPresent(previous -> {
            previous.setStatus(AutonomyPolicyStatus.SUPERSEDED);
            versions.save(previous);
            audit(policyId, previous.getVersion(), AutonomyAuditAction.POLICY_SUPERSEDED, null,
                    "superseded by version " + version);
        });
        draft.approve(approver, now);
        versions.save(draft);
        audit(policyId, version, AutonomyAuditAction.POLICY_APPROVED, null, "contentHash " + draft.getContentHash());
        var dto = toDto(draft);
        notifier.notify(reviewers(spec), new AutonomyNotification(policyId, version, spec.name(),
                AutonomyAuditAction.POLICY_APPROVED, null, "Autonomy policy '" + spec.name() + "' version " + version
                + " approved"));
        return dto;
    }

    @Transactional
    public AutonomyPolicy revoke(UUID policyId, String reason) {
        // Revoking is final for the version; switching autonomy off (lowering the level) stays open to everybody
        var approved = versions.findByPolicyIdAndStatus(policyId, AutonomyPolicyStatus.APPROVED)
                .orElseThrow(() -> new AutonomyPolicyConflictException("Policy " + policyId + " has no approved version"));
        requireMayDecideOn(PolicyJson.fromJson(approved.getSpecJson()), "revoke this autonomy policy");
        approved.setStatus(AutonomyPolicyStatus.REVOKED);
        versions.save(approved);
        audit(policyId, approved.getVersion(), AutonomyAuditAction.POLICY_REVOKED, null, reason);
        // A later approved version starts again without autonomy
        var level = findLevel(policyId);
        if (level.getLevel() != AutonomyLevel.PROPOSE_ONLY) {
            changeLevel(level, AutonomyLevel.PROPOSE_ONLY, actor.id(), "policy revoked");
        }
        var spec = PolicyJson.fromJson(approved.getSpecJson());
        notifier.notify(reviewers(spec), new AutonomyNotification(policyId, approved.getVersion(), spec.name(),
                AutonomyAuditAction.POLICY_REVOKED, null, "Autonomy policy '" + spec.name() + "' revoked"
                + (reason == null ? "" : ": " + reason)));
        return toDto(approved);
    }

    /**
     * A target of a change: resource, service instance and service offering. A policy covers it if its scope lists any
     * of the three.
     */
    public record Target(UUID resourceId, UUID serviceInstanceId, UUID serviceOfferingId) {
    }

    /**
     * Completes a target with the resource and the service offering of its service instance, as recorded by the SLM
     * (they take precedence over given values). Values that cannot be resolved (no instance, unknown instance) are
     * kept as given.
     */
    public Target resolveTarget(UUID resourceId, UUID serviceInstanceId, UUID serviceOfferingId) {
        if (serviceInstanceId == null) {
            return new Target(resourceId, null, serviceOfferingId);
        }
        var resolver = serviceInstanceTargets.getIfAvailable();
        if (resolver == null) {
            LOG.warn("No ServiceInstanceTargets available: resource and service offering of service instance [{}] are"
                    + " not resolved, policies scoped by them do not cover it", serviceInstanceId);
            return new Target(resourceId, serviceInstanceId, serviceOfferingId);
        }
        var resolved = resolver.resolve(serviceInstanceId);
        if (resolved.isEmpty()) {
            LOG.warn("Service instance [{}] is unknown: its resource and service offering are not resolved, policies"
                    + " scoped by them do not cover it", serviceInstanceId);
            return new Target(resourceId, serviceInstanceId, serviceOfferingId);
        }
        var instance = resolved.get();
        return new Target(instance.resourceId() != null ? instance.resourceId() : resourceId, serviceInstanceId,
                instance.serviceOfferingId() != null ? instance.serviceOfferingId() : serviceOfferingId);
    }

    /** The approved policy covering the given target, if exactly one does. */
    @Transactional(readOnly = true)
    public Optional<AutonomyPolicy> getEffectivePolicy(UUID resourceId, UUID serviceInstanceId) {
        var covering = getCoveringPolicies(resourceId, serviceInstanceId);
        return covering.size() == 1 ? Optional.of(covering.get(0)) : Optional.empty();
    }

    /** All approved policies covering the target; see {@link #getCoveringPolicies(UUID, UUID, UUID)}. */
    @Transactional(readOnly = true, noRollbackFor = RuntimeException.class)
    public List<AutonomyPolicy> getCoveringPolicies(UUID resourceId, UUID serviceInstanceId) {
        return getCoveringPolicies(resourceId, serviceInstanceId, null);
    }

    /**
     * All approved policies covering the target, whose service instance is completed with its resource and offering
     * ({@link #resolveTarget}). Normally at most one; more if, e.g., one policy covers a resource or an offering and
     * another a service instance on that resource or of that offering (scopes are only compared by id of the same kind
     * on approval).
     */
    @Transactional(readOnly = true, noRollbackFor = RuntimeException.class)
    public List<AutonomyPolicy> getCoveringPolicies(UUID resourceId, UUID serviceInstanceId, UUID serviceOfferingId) {
        return coveringPolicies(resolveTarget(resourceId, serviceInstanceId, serviceOfferingId));
    }

    private List<AutonomyPolicy> coveringPolicies(Target target) {
        return versions.findByStatus(AutonomyPolicyStatus.APPROVED).stream()
                .map(AutonomyPolicyService::toDto)
                .filter(p -> p.spec().scope().covers(target.resourceId(), target.serviceInstanceId(),
                        target.serviceOfferingId()))
                .sorted(Comparator.comparing(AutonomyPolicy::policyId))
                .toList();
    }

    /**
     * Whether the policy covers the service instance: its approved version or, if it has none, its latest version
     * lists the instance, its resource or its service offering in its scope. False if the policy does not exist.
     */
    @Transactional(readOnly = true)
    public boolean policyCoversServiceInstance(UUID policyId, UUID serviceInstanceId) {
        var approved = versions.findByPolicyIdAndStatus(policyId, AutonomyPolicyStatus.APPROVED);
        var relevant = approved.isPresent() ? approved : versions.findFirstByPolicyIdOrderByVersionDesc(policyId);
        return relevant.map(v -> coversServiceInstance(v, serviceInstanceId)).orElse(false);
    }

    /**
     * Whether this version of the policy lists the service instance, its resource or its service offering in its scope.
     * False if it does not exist.
     */
    @Transactional(readOnly = true)
    public boolean versionCoversServiceInstance(UUID policyId, int version, UUID serviceInstanceId) {
        return versions.findByPolicyIdAndVersion(policyId, version)
                .map(v -> coversServiceInstance(v, serviceInstanceId))
                .orElse(false);
    }

    private boolean coversServiceInstance(AutonomyPolicyVersionEntity version, UUID serviceInstanceId) {
        if (serviceInstanceId == null) {
            return false;
        }
        var target = resolveTarget(null, serviceInstanceId, null);
        return PolicyJson.fromJson(version.getSpecJson()).scope()
                .covers(target.resourceId(), target.serviceInstanceId(), target.serviceOfferingId());
    }

    // ---------------------------------------------------------------- autonomy level

    @Transactional(readOnly = true)
    public AutonomyLevelState getLevel(UUID policyId) {
        return toDto(findLevel(policyId));
    }

    /**
     * The global autonomy level: an upper bound for the level of every policy. PROPOSE_ONLY is the global kill switch:
     * no change request is approved automatically by a policy any more. Rollbacks of agents to the directly previous
     * version follow their own rule of the change requests (daily limit) and keep running.
     */
    @Transactional(readOnly = true)
    public AutonomyLevelState getGlobalLevel() {
        return toDto(levels.findById(GLOBAL_LEVEL_ID).orElseGet(AutonomyPolicyService::defaultGlobalLevel));
    }

    /** Lowering is open to everybody allowed to call the API; raising requires a signed-in SLM admin. */
    @Transactional
    public AutonomyLevelState setGlobalLevel(AutonomyLevel level, String reason) {
        if (level == null) {
            throw new AutonomyPolicyInvalidException("level is required");
        }
        var entity = levels.findForUpdate(GLOBAL_LEVEL_ID).orElseGet(AutonomyPolicyService::defaultGlobalLevel);
        if (level == entity.getLevel()) {
            return toDto(entity);
        }
        if (level.getValue() > entity.getLevel().getValue() && !actor.isAdminPerson()) {
            throw new AutonomyPolicyForbiddenException("Not allowed to raise the global autonomy level");
        }
        return changeLevel(entity, level, actor.id(), reason);
    }

    /**
     * Creates the row of the global level (on) at start-up if it is missing, so that evaluations always lock it and
     * switching autonomy off waits for running evaluations from the very first time.
     */
    @org.springframework.context.event.EventListener(org.springframework.boot.context.event.ApplicationReadyEvent.class)
    @Transactional
    public void ensureGlobalLevel() {
        if (!levels.existsById(GLOBAL_LEVEL_ID)) {
            try {
                levels.saveAndFlush(defaultGlobalLevel());
            } catch (org.springframework.dao.DataIntegrityViolationException e) {
                LOG.debug("Global autonomy level was created concurrently");
            }
        }
    }

    /**
     * Why an automatic approval by the given policy version no longer holds before its change request starts:
     * autonomy switched off globally or for the policy, or the version revoked. Empty if it still holds.
     */
    @Transactional(readOnly = true, noRollbackFor = RuntimeException.class)
    public Optional<String> approvalNoLongerHolds(UUID policyId, Integer version) {
        // revoking also switches the level off: check it first so that the reason names the revocation
        var revoked = version == null || versions.findByPolicyIdAndVersion(policyId, version)
                .map(v -> v.getStatus() == AutonomyPolicyStatus.REVOKED).orElse(true);
        if (revoked) {
            return Optional.of("Policy " + policyId + " version " + version + " was revoked after the automatic approval");
        }
        if (globalLevel() == AutonomyLevel.PROPOSE_ONLY) {
            return Optional.of("Autonomy was switched off globally after the automatic approval");
        }
        var level = levels.findById(policyId).map(AutonomyLevelEntity::getLevel).orElse(AutonomyLevel.PROPOSE_ONLY);
        if (level == AutonomyLevel.PROPOSE_ONLY) {
            return Optional.of("Autonomy of policy " + policyId + " was switched off after the automatic approval");
        }
        return Optional.empty();
    }

    private AutonomyLevel globalLevel() {
        return levels.findById(GLOBAL_LEVEL_ID).map(AutonomyLevelEntity::getLevel).orElse(AutonomyLevel.ENVELOPE);
    }

    private static AutonomyLevelEntity defaultGlobalLevel() {
        var entity = new AutonomyLevelEntity(GLOBAL_LEVEL_ID);
        entity.change(AutonomyLevel.ENVELOPE, null, Instant.EPOCH, null);
        return entity;
    }

    /**
     * Switches the autonomy level. Anybody allowed to call the API may lower it (kill switch); raising it requires the
     * right to approve policies and an approved policy version.
     */
    @Transactional
    public AutonomyLevelState setLevel(UUID policyId, AutonomyLevel level, String reason) {
        if (level == null) {
            throw new AutonomyPolicyInvalidException("level is required");
        }
        var entity = findLevel(policyId);
        var current = entity.getLevel();
        if (level == current) {
            return toDto(entity);
        }
        if (level.getValue() > current.getValue()) {
            var approved = versions.findByPolicyIdAndStatus(policyId, AutonomyPolicyStatus.APPROVED)
                    .orElseThrow(() -> new AutonomyPolicyConflictException("Policy " + policyId
                            + " has no approved version, autonomy cannot be raised"));
            requireMayDecideOn(PolicyJson.fromJson(approved.getSpecJson()), "raise the autonomy level");
        }
        return changeLevel(entity, level, actor.id(), reason);
    }

    private AutonomyLevelState changeLevel(AutonomyLevelEntity entity, AutonomyLevel level, String by, String reason) {
        var previous = entity.getLevel();
        entity.change(level, by, now(), reason);
        levels.save(entity);
        audit(entity.getPolicyId(), null, AutonomyAuditAction.LEVEL_CHANGED, null,
                previous + " -> " + level + (reason == null ? "" : ": " + reason), by);
        var change = "changed from " + previous + " to " + level + (reason == null ? "" : ": " + reason);
        if (GLOBAL_LEVEL_ID.equals(entity.getPolicyId())) {
            // The global level has no spec of its own: inform the SLM admins and the reviewers of all policies.
            notifier.notify(allReviewers(), new AutonomyNotification(entity.getPolicyId(), null, "Global autonomy level",
                    AutonomyAuditAction.LEVEL_CHANGED, null, "Global autonomy level " + change + " (by " + by + ")"));
        } else {
            latestSpec(entity.getPolicyId()).ifPresent(spec -> notifier.notify(reviewers(spec),
                    new AutonomyNotification(entity.getPolicyId(), null, spec.name(), AutonomyAuditAction.LEVEL_CHANGED,
                            null, "Autonomy level of '" + spec.name() + "' " + change)));
        }
        return toDto(entity);
    }

    // ---------------------------------------------------------------- evaluation

    /**
     * Evaluates a change proposal against the policy of its target. A dry run only computes the result; otherwise the
     * decision is recorded in the audit log and the reviewers are informed.
     */
    @Transactional
    public AutonomyEvaluation evaluate(ChangeProposal proposal, boolean dryRun) {
        return evaluate(proposal, null, dryRun);
    }

    /**
     * As {@link #evaluate(ChangeProposal, boolean)}; with {@code perTarget} (a change without a single target, e.g. a
     * rollout) the policy covering the whole change decides by
     * {@link AutonomyPolicyEvaluator#evaluateTargets what it does to each target}.
     */
    private AutonomyEvaluation evaluate(ChangeProposal proposal, List<ChangeProposal> perTarget, boolean dryRun) {
        if (proposal.targetResourceId() == null && proposal.targetServiceInstanceId() == null && perTarget == null) {
            throw new AutonomyPolicyInvalidException("targetResourceId or targetServiceInstanceId is required");
        }
        proposal = withResolvedTarget(proposal);
        var covering = coveringPolicies(new Target(proposal.targetResourceId(), proposal.targetServiceInstanceId(),
                proposal.targetServiceOfferingId()));
        if (covering.isEmpty()) {
            return AutonomyEvaluation.abstain();
        }
        if (covering.size() > 1) {
            var first = covering.get(0);
            return new AutonomyEvaluation(AutonomyDecision.REQUIRE_HUMAN, first.policyId(), first.version(),
                    null, null, null, List.of("The target is covered by " + covering.size() + " autonomy policies ("
                    + covering.stream().map(AutonomyPolicy::approverRef).collect(Collectors.joining(", ")) + ")"));
        }
        var policy = covering.get(0);
        var result = evaluateAgainst(policy, proposal, perTarget);
        if (!dryRun) {
            record(proposal, policy, result);
        }
        return result;
    }

    private AutonomyEvaluation evaluateAgainst(AutonomyPolicy policy, ChangeProposal proposal,
                                               List<ChangeProposal> perTarget) {
        if (globalLevel() == AutonomyLevel.PROPOSE_ONLY) {
            return requireHuman(policy, AutonomyLevel.PROPOSE_ONLY, "Autonomy is switched off globally");
        }
        var level = findLevel(policy.policyId()).getLevel();
        var result = perTarget == null
                ? AutonomyPolicyEvaluator.evaluate(proposal, policy, level, changeRequestHistory, now())
                : AutonomyPolicyEvaluator.evaluateTargets(proposal, perTarget, policy, level, changeRequestHistory,
                        now());
        if (level == AutonomyLevel.PROPOSE_ONLY) {
            return result;
        }
        var changed = changedVersions(policy, perTarget == null ? List.of(proposal) : perTarget);
        if (changed.isEmpty()) {
            return result;
        }
        var reasons = new java.util.ArrayList<>(result.reasons());
        reasons.addAll(changed);
        return new AutonomyEvaluation(AutonomyDecision.REQUIRE_HUMAN, policy.policyId(), policy.version(), level, null,
                null, List.copyOf(reasons));
    }

    /**
     * Why the target versions of the proposals are not the ones the policy was approved with. A policy lists versions
     * by id, but the content of a version can change as long as it is not in use: only the content recorded with the
     * policy is approved, whoever changed it. Versions the policy does not list are left to the evaluator.
     */
    private List<String> changedVersions(AutonomyPolicy policy, List<ChangeProposal> proposals) {
        var listed = listedVersions(policy.spec());
        var targetVersions = proposals.stream().flatMap(p -> p.changes().stream())
                .filter(c -> Change.KEY_VERSION.equals(c.key()) && listed.contains(c.newValue()))
                .map(ChangeProposal.Change::newValue).distinct().toList();
        if (targetVersions.isEmpty()) {
            return List.of();
        }
        var recorded = recordedVersionHashes(findVersion(policy.policyId(), policy.version()));
        var reasons = new java.util.ArrayList<String>();
        for (var version : targetVersions) {
            var hash = recorded.get(version);
            if (hash == null) {
                reasons.add("The policy was approved without the content of version " + version
                        + ": a new policy version has to be approved");
            } else if (!hash.equals(currentVersionHash(version).orElse(null))) {
                reasons.add("The content of version " + version + " has changed since the policy was approved");
            }
        }
        return reasons;
    }

    /** The approver decides on the versions as they were when the draft was saved. */
    private void requireVersionsUnchangedSinceDraft(AutonomyPolicyVersionEntity draft, AutonomyPolicySpec spec) {
        var recorded = recordedVersionHashes(draft);
        var current = currentVersionHashes(spec);
        var changed = listedVersions(spec).stream()
                .filter(v -> !java.util.Objects.equals(recorded.get(v), current.get(v))).toList();
        if (!changed.isEmpty()) {
            throw new AutonomyPolicyConflictException("The content of the service offering versions " + changed
                    + " has changed since the draft was saved: check them and save the draft again");
        }
    }

    private static java.util.Map<String, String> recordedVersionHashes(AutonomyPolicyVersionEntity entity) {
        return entity.getVersionContentHashesJson() == null ? java.util.Map.of()
                : PolicyJson.mapFromJson(entity.getVersionContentHashesJson());
    }

    /** Current content hashes of the versions a spec lists by id; unknown versions are left out. */
    private java.util.Map<String, String> currentVersionHashes(AutonomyPolicySpec spec) {
        var hashes = new java.util.TreeMap<String, String>();
        listedVersions(spec).forEach(v -> currentVersionHash(v).ifPresent(hash -> hashes.put(v, hash)));
        return hashes;
    }

    private Optional<String> currentVersionHash(String versionId) {
        var hashes = versionContentHash.getIfAvailable();
        if (hashes == null) {
            return Optional.empty();
        }
        try {
            return hashes.hashOf(UUID.fromString(versionId));
        } catch (IllegalArgumentException e) {
            return Optional.empty();   // no version id
        }
    }

    private static List<String> listedVersions(AutonomyPolicySpec spec) {
        return spec.envelope().allowedChanges().stream()
                .filter(a -> Change.KEY_VERSION.equals(a.key()) && a.allowedValues() != null)
                .flatMap(a -> a.allowedValues().stream()).filter(java.util.Objects::nonNull).distinct().toList();
    }

    private static AutonomyEvaluation requireHuman(AutonomyPolicy policy, AutonomyLevel level, String reason) {
        return new AutonomyEvaluation(AutonomyDecision.REQUIRE_HUMAN, policy.policyId(), policy.version(), level, null,
                null, List.of(reason));
    }

    /**
     * As {@link #evaluateForChangeRequest(ChangeProposal)} for a firmware update of one or more devices: the policy is
     * found by the devices, and one policy has to list all of them. As soon as a policy covers one of the devices, the
     * update of all needs its approval.
     *
     * @param whole     the change request, its {@code affectedIds} are the devices
     * @param perDevice what it does to each device; empty if unknown
     */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY, noRollbackFor = RuntimeException.class)
    public AutonomyEvaluation evaluateFirmwareUpdate(ChangeProposal whole, List<ChangeProposal> perDevice) {
        levels.findForUpdate(GLOBAL_LEVEL_ID);
        var devices = whole.affectedIds().stream().distinct().toList();
        var covering = new java.util.TreeMap<UUID, AutonomyPolicy>();
        var uncovered = new java.util.ArrayList<UUID>();
        for (var device : devices) {
            var policies = getCoveringPolicies(device, null);
            policies.forEach(p -> covering.put(p.policyId(), p));
            if (policies.isEmpty()) {
                uncovered.add(device);
            }
        }
        if (covering.isEmpty()) {
            return AutonomyEvaluation.abstain();
        }
        covering.keySet().forEach(levels::findForUpdate);
        var policy = covering.firstEntry().getValue();
        if (covering.size() > 1) {
            return requireHuman(policy, null, "The devices are covered by " + covering.size() + " autonomy policies ("
                    + covering.values().stream().map(AutonomyPolicy::approverRef).collect(Collectors.joining(", "))
                    + "), one policy has to cover all of them");
        }
        if (!uncovered.isEmpty()) {
            return requireHuman(policy, null, "Devices not covered by the policy: " + uncovered);
        }
        var planned = perDevice.stream().map(ChangeProposal::targetResourceId).toList();
        if (planned.size() != devices.size() || !new HashSet<>(planned).equals(new HashSet<>(devices))) {
            return requireHuman(policy, null, "What the firmware update does to each device is unknown");
        }
        return devices.size() == 1 ? evaluateAgainst(policy, perDevice.get(0), null)
                : evaluateAgainst(policy, whole, perDevice);
    }

    /**
     * Evaluation for a change request on submission. Must run in the transaction that approves the change request: the
     * level rows of the covering policies are locked until it commits, so concurrent submissions on the same policy are
     * evaluated one after the other (rate limit, no stacking). Records nothing; see {@link #recordEvaluation}.
     */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY, noRollbackFor = RuntimeException.class)
    public AutonomyEvaluation evaluateForChangeRequest(ChangeProposal proposal) {
        return evaluateForChangeRequest(proposal, null);
    }

    /**
     * As {@link #evaluateForChangeRequest(ChangeProposal)} for a change request without a single target (e.g. a
     * rollout): {@code proposal} names its offering, {@code perTarget} what it does to each target (null: a change
     * request with a single target).
     */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY, noRollbackFor = RuntimeException.class)
    public AutonomyEvaluation evaluateForChangeRequest(ChangeProposal proposal, List<ChangeProposal> perTarget) {
        // the global switch first (same lock order everywhere): switching it off waits for running evaluations
        levels.findForUpdate(GLOBAL_LEVEL_ID);
        for (var policy : getCoveringPolicies(proposal.targetResourceId(), proposal.targetServiceInstanceId(),
                proposal.targetServiceOfferingId())) {
            levels.findForUpdate(policy.policyId());
        }
        return evaluate(proposal, perTarget, true);
    }

    /**
     * Records a decision computed by a dry run (audit log and notification), once the caller has applied it, e.g.
     * when a change request was approved automatically or escalated because of the policy.
     */
    @Transactional(noRollbackFor = RuntimeException.class)
    public void recordEvaluation(ChangeProposal proposal, AutonomyEvaluation result) {
        if (result.policyId() == null || result.policyVersion() == null) {
            return;
        }
        record(proposal, toDto(findVersion(result.policyId(), result.policyVersion())), result);
    }

    private void record(ChangeProposal proposal, AutonomyPolicy policy, AutonomyEvaluation result) {
        var spec = policy.spec();
        if (result.decision() == AutonomyDecision.AUTO_APPROVE) {
            var changes = proposal.changes().stream()
                    .map(c -> c.key() + ": " + c.oldValue() + " -> " + c.newValue())
                    .collect(Collectors.joining(", "));
            audit(policy.policyId(), policy.version(), AutonomyAuditAction.AUTO_APPROVED, proposal.changeRequestId(),
                    // What was changed is recorded on the change request (referenced by id), not copied here
                    (result.contentHash() == null ? "" : "contentHash " + result.contentHash())
                            + (result.reviewDueAt() == null ? "" : (result.contentHash() == null ? "" : ", ")
                            + "review due " + result.reviewDueAt()));
            notifier.notify(reviewers(spec), new AutonomyNotification(policy.policyId(), policy.version(), spec.name(),
                    AutonomyAuditAction.AUTO_APPROVED, proposal.changeRequestId(),
                    "Change approved automatically within '" + spec.name() + "': " + changes
                            + (result.reviewDueAt() == null ? "" : ". Please review by " + result.reviewDueAt())));
        } else if (result.decision() == AutonomyDecision.REQUIRE_HUMAN) {
            var reasons = String.join("; ", result.reasons());
            audit(policy.policyId(), policy.version(), AutonomyAuditAction.ESCALATED, proposal.changeRequestId(), reasons);
            notifier.notify(reviewers(spec), new AutonomyNotification(policy.policyId(), policy.version(), spec.name(),
                    AutonomyAuditAction.ESCALATED, proposal.changeRequestId(),
                    "Change outside the envelope of '" + spec.name() + "', approval required: " + reasons));
        }
    }

    /**
     * The proposal with the resource and service offering of its service instance. The rate limit and the stacking
     * rule keep counting per resource and instance (never per offering), see {@link AutonomyPolicyEvaluator}.
     */
    private ChangeProposal withResolvedTarget(ChangeProposal proposal) {
        var target = resolveTarget(proposal.targetResourceId(), proposal.targetServiceInstanceId(),
                proposal.targetServiceOfferingId());
        return proposal.withTarget(target.resourceId(), target.serviceInstanceId(), target.serviceOfferingId());
    }

    // ---------------------------------------------------------------- review

    /**
     * Handles automatic approvals whose review deadline has passed: depending on the policy, the autonomy level is
     * lowered to {@link AutonomyLevel#PROPOSE_ONLY} and/or the reviewers are informed. This happens once per change
     * request; as long as the review stays open, the reviewers are only reminded at the configured interval (zero: no
     * reminders). A reminder never changes the level: somebody who may approve the policy may have raised it on
     * purpose in the meantime.
     */
    @Transactional
    public int processOverdueReviews() {
        int handled = 0;
        for (var overdue : changeRequestHistory.findOverdueReviews(now())) {
            var lastHandled = audit.findFirstByChangeRequestIdAndActionOrderByTimestampDesc(overdue.changeRequestId(),
                    AutonomyAuditAction.REVIEW_OVERDUE);
            if (lastHandled.isPresent() && !reminderDue(lastHandled.get().getTimestamp())) {
                continue;
            }
            var policyId = AutonomyPolicy.policyIdOfApproverRef(overdue.approverRef());
            if (policyId == null || !levels.existsById(policyId)) {
                continue;
            }
            var spec = latestSpec(policyId).orElse(null);
            if (lastHandled.isPresent()) {
                remindOfOverdueReview(policyId, spec, overdue);
                handled++;
                continue;
            }
            var action = spec != null && spec.review() != null ? spec.review().onOverdue()
                    : OverdueReviewAction.LOWER_TO_PROPOSE_ONLY;
            audit(policyId, null, AutonomyAuditAction.REVIEW_OVERDUE, overdue.changeRequestId(),
                    "review was due " + overdue.reviewDueAt() + ", action " + action, CurrentActor.SYSTEM);
            var level = levels.findById(policyId).orElseThrow();
            if (action == OverdueReviewAction.LOWER_TO_PROPOSE_ONLY && level.getLevel() != AutonomyLevel.PROPOSE_ONLY) {
                changeLevel(level, AutonomyLevel.PROPOSE_ONLY, CurrentActor.SYSTEM,
                        "review of change request " + overdue.changeRequestId() + " overdue");
            }
            if (spec != null) {
                notifier.notify(reviewers(spec), new AutonomyNotification(policyId, null, spec.name(),
                        AutonomyAuditAction.REVIEW_OVERDUE, overdue.changeRequestId(),
                        "Review of an automatically approved change within '" + spec.name() + "' is overdue"
                                + (action == OverdueReviewAction.LOWER_TO_PROPOSE_ONLY ? "; autonomy switched off" : "")));
            }
            LOG.info("Review of change request {} overdue (policy {}), action {}", overdue.changeRequestId(), policyId, action);
            handled++;
        }
        return handled;
    }

    private boolean reminderDue(Instant lastHandled) {
        return reviewReminderInterval.isPositive() && !now().isBefore(lastHandled.plus(reviewReminderInterval));
    }

    private void remindOfOverdueReview(UUID policyId, AutonomyPolicySpec spec, ChangeRequestHistory.OverdueReview overdue) {
        audit(policyId, null, AutonomyAuditAction.REVIEW_OVERDUE, overdue.changeRequestId(),
                "reminder, review was due " + overdue.reviewDueAt(), CurrentActor.SYSTEM);
        if (spec != null) {
            notifier.notify(reviewers(spec), new AutonomyNotification(policyId, null, spec.name(),
                    AutonomyAuditAction.REVIEW_OVERDUE, overdue.changeRequestId(),
                    "Reminder: the review of an automatically approved change within '" + spec.name()
                            + "' is still open, it was due " + overdue.reviewDueAt()));
        }
        LOG.info("Review of change request {} still overdue (policy {}), reviewers reminded", overdue.changeRequestId(),
                policyId);
    }

    // ---------------------------------------------------------------- audit

    @Transactional(readOnly = true)
    public List<AutonomyAuditEntry> getAudit(UUID policyId) {
        if (!levels.existsById(policyId)) {
            throw notFound(policyId);
        }
        return audit.findByPolicyIdOrderByTimestampAsc(policyId).stream()
                .map(a -> new AutonomyAuditEntry(a.getId(), a.getPolicyId(), a.getPolicyVersion(), a.getTimestamp(),
                        a.getActor(), a.getAction(), a.getChangeRequestId(), a.getDetails()))
                .toList();
    }

    // ---------------------------------------------------------------- helpers

    /**
     * Rejects approving a policy whose scope lists a resource, service instance or service offering that an other
     * approved policy lists too. Overlaps between kinds (a resource or an offering and an instance on that resource or
     * of that offering) depend on the deployments at the time of a change and are handled at evaluation: a target
     * covered by more than one approved policy is not approved automatically and has no effective policy.
     */
    private void checkNoOverlap(UUID policyId, AutonomyPolicySpec spec) {
        for (var other : versions.findByStatus(AutonomyPolicyStatus.APPROVED)) {
            if (other.getPolicyId().equals(policyId)) {
                continue;
            }
            if (PolicyJson.fromJson(other.getSpecJson()).scope().overlaps(spec.scope())) {
                throw new AutonomyPolicyConflictException("Scope overlaps with approved policy " + other.getPolicyId()
                        + "; a target can be covered by one approved policy only");
            }
        }
    }

    /** Highest risk class a policy approves automatically. */
    static int maxRiskClass(AutonomyPolicySpec spec) {
        return spec.envelope().maxRiskClass();
    }

    /**
     * Spec of the approved version, else of the last version that was approved (superseded or revoked). Drafts are
     * never used, so nobody can send notifications to arbitrary users through an unapproved draft.
     */
    private Optional<AutonomyPolicySpec> latestSpec(UUID policyId) {
        return versions.findByPolicyIdOrderByVersionAsc(policyId).stream()
                .filter(v -> v.getStatus() != AutonomyPolicyStatus.DRAFT)
                .reduce((a, b) -> b)
                .map(v -> PolicyJson.fromJson(v.getSpecJson()));
    }

    /**
     * Deciding on a policy needs the right to approve its highest risk class and, like the approval of a single change
     * request, access to the targets: the actor may read every resource and service instance of the scope (and the
     * resources these instances run on). A service offering covers instances and deployments on any resource, so a
     * scope with offerings is decided by an SLM admin only. Fails closed if a target cannot be resolved or checked.
     */
    private void requireMayDecideOn(AutonomyPolicySpec spec, String what) {
        if (!actor.mayApprovePolicies(maxRiskClass(spec))) {
            throw new AutonomyPolicyForbiddenException("Not allowed to " + what + ": risk class "
                    + maxRiskClass(spec) + " needs one of its approvers or an SLM admin");
        }
        if (actor.isAdminPerson()) {
            return;
        }
        var scope = spec.scope();
        if (!scope.serviceOfferingIds().isEmpty()) {
            throw new AutonomyPolicyForbiddenException("Not allowed to " + what
                    + ": its scope contains service offerings, which needs an SLM admin");
        }
        var resourceIds = new HashSet<>(scope.resourceIds());
        var allReadable = true;
        for (var instanceId : scope.serviceInstanceIds()) {
            var resourceId = resolveTarget(null, instanceId, null).resourceId();
            if (resourceId == null) {
                allReadable = false;
            } else {
                resourceIds.add(resourceId);
            }
        }
        if (!allReadable || !actor.mayReadTargets(resourceIds, scope.serviceInstanceIds())) {
            // does not name the targets: they may be unknown to the actor
            throw new AutonomyPolicyForbiddenException("Not allowed to " + what
                    + ": it needs read access to every resource and service instance of the scope");
        }
    }

    private void requireNoAgent() {
        if (actor.isAgent()) {
            throw new AutonomyPolicyForbiddenException("Agents may not write autonomy policies");
        }
    }

    /**
     * Recipients of a change of the global level: the SLM admins (realm role {@code slm-admin}) and the reviewers of
     * all policies except the global row, without duplicates. A failing Keycloak lookup does not stop the change.
     */
    private List<String> allReviewers() {
        var result = new java.util.LinkedHashSet<String>();
        var keycloak = keycloakAdminClient.getIfAvailable();
        if (keycloak != null) {
            try {
                result.addAll(keycloak.getUserIdsAssignedToRole(ADMIN_ROLE));
            } catch (RuntimeException e) {
                LOG.warn("Could not look up the users with role '{}': {}", ADMIN_ROLE, e.getMessage());
            }
        }
        for (var level : levels.findAll()) {
            if (!GLOBAL_LEVEL_ID.equals(level.getPolicyId())) {
                latestSpec(level.getPolicyId()).ifPresent(spec -> result.addAll(reviewers(spec)));
            }
        }
        return List.copyOf(result);
    }

    private static List<String> reviewers(AutonomyPolicySpec spec) {
        return spec.review() == null ? List.of() : spec.review().notifyUserIds();
    }

    private AutonomyPolicyVersionEntity findVersion(UUID policyId, int version) {
        return versions.findByPolicyIdAndVersion(policyId, version).orElseThrow(() ->
                new AutonomyPolicyNotFoundException("Version " + version + " of autonomy policy " + policyId + " not found"));
    }

    private AutonomyLevelEntity findLevel(UUID policyId) {
        if (GLOBAL_LEVEL_ID.equals(policyId)) {
            throw notFound(policyId);
        }
        return levels.findById(policyId).orElseThrow(() -> notFound(policyId));
    }

    private void audit(UUID policyId, Integer version, AutonomyAuditAction action, UUID changeRequestId, String details) {
        audit(policyId, version, action, changeRequestId, details, actor.id());
    }

    private void audit(UUID policyId, Integer version, AutonomyAuditAction action, UUID changeRequestId, String details,
                       String by) {
        audit.save(new AutonomyAuditEntity(policyId, version, now(), by, action, changeRequestId, details));
    }

    private Instant now() {
        return clock.instant();
    }

    private static AutonomyPolicyNotFoundException notFound(UUID policyId) {
        return new AutonomyPolicyNotFoundException("Autonomy policy " + policyId + " not found");
    }

    static AutonomyPolicy toDto(AutonomyPolicyVersionEntity e) {
        return new AutonomyPolicy(e.getPolicyId(), e.getVersion(), e.getStatus(), e.getContentHash(), e.getCreatedBy(),
                e.getCreatedAt(), e.getApprovedBy(), e.getApprovedAt(), PolicyJson.fromJson(e.getSpecJson()));
    }

    private static AutonomyLevelState toDto(AutonomyLevelEntity e) {
        return new AutonomyLevelState(e.getPolicyId(), e.getLevel(), e.getChangedBy(), e.getChangedAt(), e.getReason());
    }
}
