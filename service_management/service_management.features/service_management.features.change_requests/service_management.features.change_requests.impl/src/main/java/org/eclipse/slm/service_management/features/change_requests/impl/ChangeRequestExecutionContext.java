package org.eclipse.slm.service_management.features.change_requests.impl;

import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Marks the current thread as executing a change request, so that the {@link ChangeControlGuardImpl} lets its
 * operation pass. Only set by {@link ChangeRequestExecutor} around the synchronous call of the deployment handlers.
 */
final class ChangeRequestExecutionContext {

    record Execution(UUID changeRequestId, UUID targetResourceId, UUID targetServiceInstanceId) {
    }

    private static final ThreadLocal<Execution> CURRENT = new ThreadLocal<>();

    private ChangeRequestExecutionContext() {
    }

    static Optional<Execution> current() {
        return Optional.ofNullable(CURRENT.get());
    }

    static <T> T runAs(Execution execution, Supplier<T> operation) {
        var previous = CURRENT.get();
        CURRENT.set(execution);
        try {
            return operation.get();
        } finally {
            if (previous == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(previous);
            }
        }
    }
}
