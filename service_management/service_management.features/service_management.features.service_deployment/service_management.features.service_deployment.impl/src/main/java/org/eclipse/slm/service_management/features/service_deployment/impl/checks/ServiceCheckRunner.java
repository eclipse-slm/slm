package org.eclipse.slm.service_management.features.service_deployment.impl.checks;

import org.eclipse.slm.ansible_service.api.messaging.AnsibleJobEventMessage;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus;
import org.eclipse.slm.common.utils.keycloak.KeycloakTokenUtil;
import org.eclipse.slm.resource_management.features.capabilities.model.DeploymentCapability;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.ActionType;
import org.eclipse.slm.resource_management.service.client.ResourceManagementClientFactory;
import org.eclipse.slm.service_management.features.service_deployment.api.checks.CheckJobRun;
import org.eclipse.slm.service_management.features.service_deployment.api.checks.CheckResult;
import org.eclipse.slm.service_management.features.service_deployment.api.checks.CheckSpec;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstance;
import org.eclipse.slm.service_management.features.service_deployment.impl.deployment.AbstractServiceDeploymentHandler;
import org.eclipse.slm.service_management.features.service_deployment.impl.jobs.ServiceJobRegistry;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancePersistence;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Runs the CHECK action (playbook) of the capability hosting a service instance once and reports whether its
 * condition is met. Building block for callers that repeat it (a gate that waits until a condition holds, a
 * verification during an observation window): they keep their own loop and use {@link CheckSpec} for its parameters.
 *
 * <p>Job outcome: playbook succeeded = {@link CheckResult#PASSED}, playbook failed = {@link CheckResult#FAILED},
 * anything else (timeout, cancel, rejected submission, no result in time) = {@link CheckResult#ERROR}. The check
 * playbook receives {@code resource_id}, {@code service_id}, {@code service_name} and the spec's parameters.
 * At most one check per service instance runs at a time.
 */
@Component
public class ServiceCheckRunner extends AbstractServiceDeploymentHandler {

    private static final Logger LOG = LoggerFactory.getLogger(ServiceCheckRunner.class);

    /** Minutes added to the job timeout before a missing job event counts as {@link CheckResult#ERROR}. */
    static final int RESULT_GRACE_MINUTES = 5;

    public ServiceCheckRunner(ResourceManagementClientFactory resourceManagementClientFactory,
                              ServiceInstancePersistence serviceInstancePersistence,
                              ServiceJobRegistry serviceJobRegistry) {
        super(resourceManagementClientFactory, serviceInstancePersistence, serviceJobRegistry);
    }

    /** Starts one check; the future never fails, problems are reported as {@link CheckResult#ERROR}. */
    public CompletableFuture<CheckResult> runOnce(JwtAuthenticationToken jwtAuthenticationToken,
                                                  ServiceInstance serviceInstance, CheckSpec spec) {
        return this.runOnce(jwtAuthenticationToken, serviceInstance, spec, null);
    }

    /**
     * Like {@link #runOnce(JwtAuthenticationToken, ServiceInstance, CheckSpec)} for a check the caller runs as the
     * service account for a user: that user ({@code onBehalfOf}, subject) may read the log of the check job.
     */
    public CompletableFuture<CheckResult> runOnce(JwtAuthenticationToken jwtAuthenticationToken,
                                                  ServiceInstance serviceInstance, CheckSpec spec, String onBehalfOf) {
        try {
            var serviceHoster = this.getServiceHoster(jwtAuthenticationToken, serviceInstance.getCapabilityServiceId());
            var deploymentCapability = (DeploymentCapability) serviceHoster.getCapabilityService().getCapability();
            var action = this.getAnsibleDeployCapabilityAction(ActionType.CHECK, serviceHoster, jwtAuthenticationToken);
            var serviceName = serviceHoster.getCapabilityService().getServiceName();

            var vars = new HashMap<String, Object>(spec.getParameters());
            vars.put("resource_id", serviceInstance.getResourceId().toString());
            vars.put("service_id", serviceInstance.getId().toString());
            vars.put("service_name", serviceName);

            var jobRun = new CheckJobRun(KeycloakTokenUtil.getUserUuid(jwtAuthenticationToken), serviceInstance.getId(),
                    new CompletableFuture<>());
            jobRun.setOnBehalfOf(onBehalfOf);
            this.runAnsibleCapabilityAction(KeycloakTokenUtil.getToken(jwtAuthenticationToken), action,
                    serviceInstance.getResourceId(), serviceName, vars, jobRun);
            var timeoutMinutes = jobRun.getTimeoutMinutes() != null ? jobRun.getTimeoutMinutes() : 15;
            return jobRun.getResult().completeOnTimeout(CheckResult.ERROR,
                    timeoutMinutes + RESULT_GRACE_MINUTES, TimeUnit.MINUTES);
        } catch (Exception e) {
            // Class name only: messages of Keycloak / Consul client exceptions may contain tokens
            LOG.warn("Check of service instance [id='{}'] could not be started ({})", serviceInstance.getId(),
                    e.getClass().getSimpleName());
            return CompletableFuture.completedFuture(CheckResult.ERROR);
        }
    }

    /** Completes the result of the run after the final job event of its ansible job. */
    public void onCheckJobFinished(CheckJobRun jobRun, AnsibleJobEventMessage event) {
        jobRun.getResult().complete(toResult(event.getStatus()));
    }

    static CheckResult toResult(AnsibleJobStatus status) {
        if (status == AnsibleJobStatus.SUCCESSFUL) {
            return CheckResult.PASSED;
        }
        return status == AnsibleJobStatus.FAILED ? CheckResult.FAILED : CheckResult.ERROR;
    }
}
