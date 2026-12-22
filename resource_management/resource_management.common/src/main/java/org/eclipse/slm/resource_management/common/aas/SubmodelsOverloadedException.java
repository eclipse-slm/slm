package org.eclipse.slm.resource_management.common.aas;

import java.util.Set;

/**
 * Submodels of a resource could not be read because the limit of parallel remote reads was reached (the
 * remote submodel provider answered 503). Answered as 503 with {@code Retry-After}, so that a client does not take
 * the incomplete result for the whole one.
 */
public class SubmodelsOverloadedException extends RuntimeException {

    private final Set<String> submodelIds;

    public SubmodelsOverloadedException(String shellId, Set<String> submodelIds) {
        super("Submodels of shell " + shellId + " not read because of overload: " + String.join(", ", submodelIds));
        this.submodelIds = Set.copyOf(submodelIds);
    }

    public Set<String> getSubmodelIds() {
        return submodelIds;
    }
}
