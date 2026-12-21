package org.eclipse.slm.service_management.features.change_requests.api.guard;

import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestAction;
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
     * @param onBehalfOf  subject of the person whose rights were checked at the decision
     * @param action      action of the change request; the guard lets only operations of this action pass (a rollout
     *                    covers updates and rollbacks). Null: not bound to an action
     * @param toVersionId version the change request was approved for; the guard lets an operation that names another
     *                    version not pass. Null: not bound to a version (e.g. undeploy, rollout)
     * @param requestedVia client the change request came through (e.g. ui, an agent gateway); recorded at the jobs of
     *                    the execution instead of the SLM's own client
     */
    public record Execution(UUID changeRequestId, ChangeRequestType type, Set<UUID> resourceIds,
                            Set<UUID> serviceInstanceIds, String onBehalfOf, ChangeRequestAction action,
                            UUID toVersionId, String requestedVia) {

        public Execution {
            resourceIds = resourceIds == null ? Set.of() : Set.copyOf(resourceIds);
            serviceInstanceIds = serviceInstanceIds == null ? Set.of() : Set.copyOf(serviceInstanceIds);
        }

        /** Not bound to an action or version. */
        public Execution(UUID changeRequestId, ChangeRequestType type, Set<UUID> resourceIds,
                         Set<UUID> serviceInstanceIds, String onBehalfOf) {
            this(changeRequestId, type, resourceIds, serviceInstanceIds, onBehalfOf, null, null, null);
        }

        /** Whether an operation of this action may run within the execution. */
        public boolean permits(ChangeRequestAction operationAction) {
            if (action == null || operationAction == null) {
                return true;
            }
            if (action == ChangeRequestAction.ROLLOUT) {
                return operationAction == ChangeRequestAction.UPDATE || operationAction == ChangeRequestAction.ROLLBACK;
            }
            return action == operationAction;
        }

        /** Whether an operation to this version may run within the execution (null: the operation names none). */
        public boolean permitsVersion(UUID operationVersionId) {
            return toVersionId == null || operationVersionId == null || toVersionId.equals(operationVersionId);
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
