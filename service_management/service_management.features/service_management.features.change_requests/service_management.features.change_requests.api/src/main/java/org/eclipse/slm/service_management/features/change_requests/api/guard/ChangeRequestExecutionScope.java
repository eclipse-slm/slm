package org.eclipse.slm.service_management.features.change_requests.api.guard;

import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestType;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Marks the current thread as executing an approved change request, so that the {@link ChangeControlGuard} lets its
 * operations on exactly the affected resources / service instances pass. Set by the change request execution around
 * the call of the action handler; handlers that run their operations later (e.g. the targets of a rollout) wrap each
 * operation in {@link #runAs} with the execution they got. Other features may read it (e.g. the production window
 * gate: type EMERGENCY).
 */
public final class ChangeRequestExecutionScope {

    /**
     * @param onBehalfOf subject of the person whose rights were checked at the decision
     */
    public record Execution(UUID changeRequestId, ChangeRequestType type, Set<UUID> resourceIds,
                            Set<UUID> serviceInstanceIds, String onBehalfOf) {

        public Execution {
            resourceIds = resourceIds == null ? Set.of() : Set.copyOf(resourceIds);
            serviceInstanceIds = serviceInstanceIds == null ? Set.of() : Set.copyOf(serviceInstanceIds);
        }
    }

    private static final ThreadLocal<Execution> CURRENT = new ThreadLocal<>();

    private ChangeRequestExecutionScope() {
    }

    public static Optional<Execution> current() {
        return Optional.ofNullable(CURRENT.get());
    }

    public static <T> T runAs(Execution execution, Supplier<T> operation) {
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
