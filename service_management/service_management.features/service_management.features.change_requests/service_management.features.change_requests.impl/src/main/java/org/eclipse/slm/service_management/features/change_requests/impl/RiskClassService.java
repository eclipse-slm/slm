package org.eclipse.slm.service_management.features.change_requests.impl;

import org.eclipse.slm.service_management.features.change_requests.api.ChangeManagementRoles;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestState;
import org.eclipse.slm.service_management.features.change_requests.api.RiskClass;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * The configurable risk classes. Seeded on the first start (empty table) with four classes: 0 automatic (evidence
 * passed), 1 one person, 2 four eyes, 3 two persons and closed to agents. Roles and groups of the approvers are empty
 * in the seed (everyone with access to the target); an administrator narrows them.
 */
@Service
public class RiskClassService {

    private static final Logger LOG = LoggerFactory.getLogger(RiskClassService.class);

    /**
     * Without other configuration only administrators approve (slm-admin); slm-approver can be given to further
     * persons. Service accounts, API keys and agents never approve.
     */
    static final Set<String> APPROVERS = Set.of(ChangeManagementRoles.ADMIN, ChangeManagementRoles.APPROVER);

    static final List<RiskClass> DEFAULTS = List.of(
            new RiskClass(0, "Minimal", "No noticeable effect; approved automatically if evidence is attached and "
                    + "passed (not for agents)", 0, APPROVERS, Set.of(), true, true),
            new RiskClass(1, "Low", "One approval", 1, APPROVERS, Set.of(), true, false),
            new RiskClass(2, "High", "Four eyes", 2, APPROVERS, Set.of(), true, false),
            new RiskClass(3, "Critical", "Four eyes, closed to agents", 2, APPROVERS,
                    Set.of(), false, false));

    private final RiskClassJpaRepository repository;

    public RiskClassService(RiskClassJpaRepository repository) {
        this.repository = repository;
    }

    @EventListener(ApplicationReadyEvent.class)
    @Transactional
    public void seedDefaults() {
        if (this.repository.count() == 0) {
            DEFAULTS.forEach(this::save);
            LOG.info("Created the default risk classes 0-3 of the change management");
        }
    }

    @Transactional(readOnly = true)
    public List<RiskClass> getAll() {
        return this.repository.findAll().stream().map(RiskClassService::toDto)
                .sorted(Comparator.comparingInt(RiskClass::level)).toList();
    }

    @Transactional(readOnly = true)
    public Optional<RiskClass> find(int level) {
        return this.repository.findById(level).map(RiskClassService::toDto);
    }

    public RiskClass get(int level) {
        return this.find(level).orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "Unknown risk class " + level));
    }

    @Transactional
    public RiskClass save(RiskClass riskClass) {
        if (riskClass.level() < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Risk class level must not be negative");
        }
        if (riskClass.requiredApprovals() < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Required approvals must not be negative");
        }
        if (riskClass.requiredApprovals() == 0 && !riskClass.autoApprove()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "A risk class without required approvals must approve automatically");
        }
        var entity = this.repository.findById(riskClass.level()).orElseGet(() -> new RiskClassEntity(riskClass.level()));
        entity.name = riskClass.name() == null || riskClass.name().isBlank() ? "Class " + riskClass.level() : riskClass.name();
        entity.description = riskClass.description();
        entity.requiredApprovals = riskClass.requiredApprovals();
        entity.approverRoles = new ArrayList<>(riskClass.approverRoles() == null ? Set.of() : riskClass.approverRoles());
        entity.approverGroups = new ArrayList<>(riskClass.approverGroups() == null ? Set.of() : riskClass.approverGroups());
        entity.agentsMayPropose = riskClass.agentsMayPropose();
        entity.autoApprove = riskClass.autoApprove();
        return toDto(this.repository.save(entity));
    }

    private ChangeRequestJpaRepository changeRequests;

    private ChangeControlService changeControlService;

    @Autowired(required = false)
    void setUsages(ChangeRequestJpaRepository changeRequests, ChangeControlService changeControlService) {
        this.changeRequests = changeRequests;
        this.changeControlService = changeControlService;
    }

    /** States in which a change request still depends on the rules of its risk class. */
    static final Set<ChangeRequestState> OPEN_STATES = EnumSet.of(ChangeRequestState.DRAFT,
            ChangeRequestState.SUBMITTED, ChangeRequestState.APPROVED, ChangeRequestState.EXECUTING);

    /**
     * Deletes a risk class unless it is in use: the default risk class of the settings, or the class of a change
     * request that is not finished yet (its approval rule still applies). 409 then.
     */
    @Transactional
    public void delete(int level) {
        if (this.changeControlService != null && this.changeControlService.getSettings().defaultRiskClass() == level) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Risk class " + level
                    + " is the default risk class, choose another default first");
        }
        if (this.changeRequests != null && this.changeRequests.existsByRiskClassAndStateIn(level, OPEN_STATES)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Risk class " + level
                    + " is used by change requests that are not finished yet");
        }
        this.repository.deleteById(level);
    }

    static RiskClass toDto(RiskClassEntity entity) {
        return new RiskClass(entity.level, entity.name, entity.description, entity.requiredApprovals,
                new LinkedHashSet<>(entity.approverRoles), new LinkedHashSet<>(entity.approverGroups),
                entity.agentsMayPropose, entity.autoApprove);
    }
}
