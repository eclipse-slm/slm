package org.eclipse.slm.service_management.features.service_deployment.impl.dependencies;

import org.eclipse.slm.service_management.features.service_deployment.api.dependencies.OfferingDependencyViolation;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

/**
 * An order, update or rollback is rejected because dependencies between service offerings would not be fulfilled
 * (enforcement {@code ENFORCE}). HTTP 409 like before, but its own type so that callers that retry on other conflicts
 * (e.g. a rollout whose instance runs another operation) can tell it apart: a dependency violation is not transient.
 */
public class OfferingDependencyViolationException extends ResponseStatusException {

    private final transient List<OfferingDependencyViolation> violations;

    public OfferingDependencyViolationException(String message, List<OfferingDependencyViolation> violations) {
        super(HttpStatus.CONFLICT, message);
        this.violations = List.copyOf(violations);
    }

    public List<OfferingDependencyViolation> getViolations() {
        return violations;
    }
}
