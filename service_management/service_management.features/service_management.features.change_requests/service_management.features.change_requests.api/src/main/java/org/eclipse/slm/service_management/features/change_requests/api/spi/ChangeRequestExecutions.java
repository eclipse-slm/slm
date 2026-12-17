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

    /** The execution of the change request while it is executing, empty in any other state. */
    Optional<ChangeRequestExecutionScope.Execution> executionOf(UUID changeRequestId);
}
