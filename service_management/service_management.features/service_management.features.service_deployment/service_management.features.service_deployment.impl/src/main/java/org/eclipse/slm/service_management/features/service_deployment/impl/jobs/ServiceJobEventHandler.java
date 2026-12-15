package org.eclipse.slm.service_management.features.service_deployment.impl.jobs;

import org.eclipse.slm.ansible_service.api.messaging.AnsibleJobEventMessage;
import org.eclipse.slm.ansible_service.service.client.events.AnsibleJobEventHandler;
import org.eclipse.slm.service_management.features.service_deployment.api.checks.CheckJobRun;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.DeploymentJobRun;
import org.eclipse.slm.service_management.features.service_deployment.impl.checks.ServiceCheckRunner;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceJobRun;
import org.eclipse.slm.service_management.features.service_deployment.api.undeployment.UndeploymentJobRun;
import org.eclipse.slm.service_management.features.service_deployment.api.update.UpdateJobRun;
import org.eclipse.slm.service_management.features.service_deployment.impl.deployment.ServiceDeploymentHandler;
import org.eclipse.slm.service_management.features.service_deployment.impl.undeployment.ServiceUndeploymentHandler;
import org.eclipse.slm.service_management.features.service_deployment.impl.update.ServiceUpdateHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Set;

/**
 * Completes service operations from the job events of the ansible_service (correlation types
 * {@link ServiceJobRun#CORRELATION_TYPE_DEPLOY}, {@link ServiceJobRun#CORRELATION_TYPE_UPDATE},
 * {@link ServiceJobRun#CORRELATION_TYPE_UNDEPLOY}, id = service instance id). The events are received by the shared
 * {@link org.eclipse.slm.ansible_service.service.client.events.AnsibleJobEventListener} of
 * {@code ansible_service.service.client}.
 *
 * <p>Idempotent: non-final events are ignored; the first final event of the submitted ansible job takes the operation
 * out of the {@link ServiceJobRegistry}, so duplicates, events of other jobs and events of unknown operations are
 * ignored. The completion logic of the handlers decides on success or failure.
 */
@Component
public class ServiceJobEventHandler implements AnsibleJobEventHandler {

    private static final Logger LOG = LoggerFactory.getLogger(ServiceJobEventHandler.class);

    private final ServiceJobRegistry serviceJobRegistry;

    private final ServiceDeploymentHandler serviceDeploymentHandler;

    private final ServiceUpdateHandler serviceUpdateHandler;

    private final ServiceUndeploymentHandler serviceUndeploymentHandler;

    private final ServiceCheckRunner serviceCheckRunner;

    public ServiceJobEventHandler(ServiceJobRegistry serviceJobRegistry,
                                  ServiceDeploymentHandler serviceDeploymentHandler,
                                  ServiceUpdateHandler serviceUpdateHandler,
                                  ServiceUndeploymentHandler serviceUndeploymentHandler,
                                  ServiceCheckRunner serviceCheckRunner) {
        this.serviceCheckRunner = serviceCheckRunner;
        this.serviceJobRegistry = serviceJobRegistry;
        this.serviceDeploymentHandler = serviceDeploymentHandler;
        this.serviceUpdateHandler = serviceUpdateHandler;
        this.serviceUndeploymentHandler = serviceUndeploymentHandler;
    }

    @Override
    public Set<String> correlationTypes() {
        return Set.of(ServiceJobRun.CORRELATION_TYPE_DEPLOY, ServiceJobRun.CORRELATION_TYPE_UPDATE,
                ServiceJobRun.CORRELATION_TYPE_UNDEPLOY, ServiceJobRun.CORRELATION_TYPE_CHECK);
    }

    @Override
    public void handle(AnsibleJobEventMessage event) {
        var status = event.getStatus();
        if (status == null || !status.isFinal()) {
            return;
        }
        var optionalJobRun = this.serviceJobRegistry.claim(event);
        if (optionalJobRun.isEmpty()) {
            return;
        }
        var jobRun = optionalJobRun.get();
        LOG.info("{} of service instance [id='{}']: ansible job [id='{}'] finished with status {}",
                jobRun.getCorrelationType(), jobRun.getServiceInstanceId(), event.getJobId(), status);

        try {
            if (jobRun instanceof DeploymentJobRun deploymentJobRun) {
                this.serviceDeploymentHandler.onDeploymentJobFinished(deploymentJobRun, event);
            } else if (jobRun instanceof UpdateJobRun updateJobRun) {
                this.serviceUpdateHandler.onUpdateJobFinished(updateJobRun, event);
            } else if (jobRun instanceof UndeploymentJobRun undeploymentJobRun) {
                this.serviceUndeploymentHandler.onUndeploymentJobFinished(undeploymentJobRun, event);
            } else if (jobRun instanceof CheckJobRun checkJobRun) {
                this.serviceCheckRunner.onCheckJobFinished(checkJobRun, event);
            } else {
                LOG.warn("Ignoring ansible job event of job [id='{}'] with correlation type '{}'", event.getJobId(),
                        jobRun.getCorrelationType());
            }
        } catch (RuntimeException e) {
            // Class name only: messages of Keycloak / Consul client exceptions may contain tokens
            LOG.error("Completing {} of service instance [id='{}'] after ansible job [id='{}'] failed ({})",
                    jobRun.getCorrelationType(), jobRun.getServiceInstanceId(), event.getJobId(),
                    e.getClass().getSimpleName());
        }
    }
}
