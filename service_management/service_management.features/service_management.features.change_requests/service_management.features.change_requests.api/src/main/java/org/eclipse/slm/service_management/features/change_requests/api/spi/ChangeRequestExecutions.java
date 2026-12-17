package org.eclipse.slm.service_management.features.change_requests.api.spi;

import org.eclipse.slm.service_management.features.change_requests.api.guard.ChangeRequestExecutionScope;

import java.util.Optional;
import java.util.UUID;

/**
 * For operations of a change request that start later than its execution (e.g. a job held back by a gate until a
 * window opens): gives the execution to run them in with {@link ChangeRequestExecutionScope#runAs}, so that change
 * control lets them pass for exactly the affected targets.
 */
public interface ChangeRequestExecutions {

    /**
     * The execution of the change request while it is executing, empty in any other state. If its approval expired
     * ({@code approvalValidityHours}) or no longer holds ({@link ApprovalValidity}), the change request is failed with the reason and the result is empty: the caller
     * must not start the held-back operation and has nothing else to do.
     */
    Optional<ChangeRequestExecutionScope.Execution> executionOf(UUID changeRequestId);
}
