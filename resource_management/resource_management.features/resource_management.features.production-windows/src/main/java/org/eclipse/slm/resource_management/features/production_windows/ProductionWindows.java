package org.eclipse.slm.resource_management.features.production_windows;

import org.eclipse.slm.resource_management.common.production_windows.ProductionWindowState;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

/** The state of the production windows of the resources, evaluated now. */
@Component
public class ProductionWindows {

    private final ProductionWindowAssignmentJpaRepository assignmentRepository;
    private final ProductionWindowProfileJpaRepository profileRepository;
    private final ProductionWindowEvaluator evaluator;

    public ProductionWindows(ProductionWindowAssignmentJpaRepository assignmentRepository,
                             ProductionWindowProfileJpaRepository profileRepository, ProductionWindowEvaluator evaluator) {
        this.assignmentRepository = assignmentRepository;
        this.profileRepository = profileRepository;
        this.evaluator = evaluator;
    }

    /** The window assigned to the resource; {@link ProductionWindowState#none} if it has none. */
    public ProductionWindowState stateOf(UUID resourceId) {
        return this.assignmentRepository.findById(resourceId)
                .map(assignment -> this.stateOf(resourceId, assignment.getProfileId()))
                .orElseGet(() -> ProductionWindowState.none(resourceId));
    }

    /**
     * The window of the resource with the given profile, also if the resource has another or none meanwhile: a job
     * that waits keeps its profile.
     *
     * @throws ResponseStatusException 410 if the profile was deleted
     */
    public ProductionWindowState stateOf(UUID resourceId, UUID profileId) {
        var profile = this.profileRepository.findById(profileId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.GONE, "Production window profile '"
                        + profileId + "' was deleted"));
        var evaluation = this.evaluator.evaluate(resourceId, profile);
        return new ProductionWindowState(resourceId, profileId, evaluation.open(), evaluation.detail(),
                evaluation.openUntil(), evaluation.nextWindowStart(), profile.getTimeoutMinutes(),
                profile.getPollIntervalSeconds());
    }
}
