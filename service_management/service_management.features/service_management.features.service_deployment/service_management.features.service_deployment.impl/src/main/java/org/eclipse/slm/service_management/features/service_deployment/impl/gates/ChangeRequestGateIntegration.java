package org.eclipse.slm.service_management.features.service_deployment.impl.gates;

import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestType;
import org.eclipse.slm.service_management.features.change_requests.api.guard.ChangeRequestExecutionScope;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ChangeRequestCompletion;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ChangeRequestExecutions;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedJobLifecycle;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedJobRequest;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedJobStart;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedJobStartRefusedException;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedServiceJob;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.JobGateBypass;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Production window and change requests:
 * <ul>
 *   <li>an <b>emergency</b> change request skips the window (executed by an admin, reviewed afterwards);</li>
 *   <li>a job of a change request that waited for the window starts inside the execution of its change request, so
 *       change control lets it pass for exactly the approved targets; if the change request no longer executes (e.g.
 *       cancelled meanwhile), the start is refused;</li>
 *   <li>a job of a change request that ends without starting (timeout, cancel, refused start) fails its change
 *       request.</li>
 * </ul>
 */
@Configuration
public class ChangeRequestGateIntegration {

    @Bean
    public JobGateBypass emergencyChangeRequestBypass() {
        return ChangeRequestGateIntegration::emergencyBypassReason;
    }

    static String emergencyBypassReason(GatedJobRequest request) {
        return ChangeRequestExecutionScope.current()
                .filter(execution -> execution.type() == ChangeRequestType.EMERGENCY)
                .filter(execution -> request.getChangeRequestId() == null
                        || request.getChangeRequestId().equals(execution.changeRequestId()))
                .map(execution -> "Emergency change request " + execution.changeRequestId()
                        + " (skips the production window, reviewed afterwards)")
                .orElse(null);
    }

    @Bean
    public GatedJobLifecycle changeRequestGatedJobLifecycle(ObjectProvider<ChangeRequestExecutions> executions,
                                                            ObjectProvider<ChangeRequestCompletion> completion) {
        return new ChangeRequestLifecycle(executions, completion);
    }

    static class ChangeRequestLifecycle implements GatedJobLifecycle {

        private final ObjectProvider<ChangeRequestExecutions> executions;
        private final ObjectProvider<ChangeRequestCompletion> completion;

        ChangeRequestLifecycle(ObjectProvider<ChangeRequestExecutions> executions,
                               ObjectProvider<ChangeRequestCompletion> completion) {
            this.executions = executions;
            this.completion = completion;
        }

        @Override
        public void aroundStart(GatedServiceJob job, GatedJobStart start) throws Exception {
            var changeRequestId = job.getChangeRequestId();
            if (changeRequestId == null) {
                start.start();
                return;
            }
            var provider = this.executions.getIfAvailable();
            var execution = provider == null ? java.util.Optional.<ChangeRequestExecutionScope.Execution>empty()
                    : provider.executionOf(changeRequestId);
            if (execution.isEmpty()) {
                throw new GatedJobStartRefusedException("Change request " + changeRequestId + " is no longer executing");
            }
            try {
                ChangeRequestExecutionScope.runAs(execution.get(), () -> {
                    try {
                        start.start();
                    } catch (RuntimeException e) {
                        throw e;
                    } catch (Exception e) {
                        throw new CheckedStartException(e);
                    }
                    return null;
                });
            } catch (CheckedStartException e) {
                throw (Exception) e.getCause();
            }
        }

        @Override
        public void onEndedWithoutStart(GatedServiceJob job) {
            var changeRequestId = job.getChangeRequestId();
            var completion = this.completion.getIfAvailable();
            if (changeRequestId == null || completion == null) {
                return;
            }
            var detail = job.getFailure() != null ? job.getFailure()
                    : "Job " + job.getState() + " while waiting for the production window"
                    + (job.getCancelledBy() != null ? " (" + job.getCancelledBy() + ")" : "");
            completion.complete(changeRequestId, false, detail);
        }
    }

    /** Carries a checked exception of the start through {@link ChangeRequestExecutionScope#runAs}. */
    private static final class CheckedStartException extends RuntimeException {
        CheckedStartException(Exception cause) {
            super(cause);
        }
    }
}
