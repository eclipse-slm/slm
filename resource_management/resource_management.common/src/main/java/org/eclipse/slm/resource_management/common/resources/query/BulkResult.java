package org.eclipse.slm.resource_management.common.resources.query;

import java.util.List;
import java.util.UUID;

public record BulkResult(long changed, List<Skipped> skipped) {

    public enum BulkSkipReason {
        /** The resource does not exist or the caller may not change it (not told apart on purpose). */
        NOT_FOUND,
        /** The resource already is as requested. */
        UNCHANGED
    }

    public record Skipped(UUID id, BulkSkipReason reason) {
    }
}
