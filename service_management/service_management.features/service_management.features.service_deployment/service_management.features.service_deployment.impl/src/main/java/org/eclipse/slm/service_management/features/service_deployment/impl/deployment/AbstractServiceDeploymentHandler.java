package org.eclipse.slm.service_management.features.service_deployment.impl.deployment;

import org.eclipse.slm.awx.client.AwxCredential;
import org.eclipse.slm.awx.client.observer.*;
import org.eclipse.slm.awx.model.ExtraVars;
import org.eclipse.slm.resource_management.features.capabilities.model.Capability;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.ActionType;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.AnsibleAction;
import org.eclipse.slm.resource_management.features.capabilities.providers.ServiceHoster;
import org.eclipse.slm.resource_management.features.capabilities.providers.ServiceHosterFilter;
import org.eclipse.slm.resource_management.service.client.ResourceManagementClientFactory;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.CapabilityServiceNotFoundException;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancesConsulClient;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import javax.net.ssl.SSLException;
import java.util.UUID;

public class AbstractServiceDeploymentHandler {

    protected final ResourceManagementClientFactory resourceManagementClientFactory;

    protected final ServiceInstancesConsulClient serviceInstancesConsulClient;

    protected final AwxJobObserverInitializer awxJobObserverInitializer;

    protected final AwxJobExecutor awxJobExecutor;

    public AbstractServiceDeploymentHandler(ResourceManagementClientFactory resourceManagementClientFactory, ServiceInstancesConsulClient serviceInstancesConsulClient, AwxJobObserverInitializer awxJobObserverInitializer, AwxJobExecutor awxJobExecutor) {
        this.resourceManagementClientFactory = resourceManagementClientFactory;
        this.serviceInstancesConsulClient = serviceInstancesConsulClient;
        this.awxJobObserverInitializer = awxJobObserverInitializer;
        this.awxJobExecutor = awxJobExecutor;
    }

    protected AnsibleAction getAwxDeployCapabilityAction(ActionType actionType, Capability capability) {
        if (capability.getActions().containsKey(actionType)) {
            var capabilityAction = capability.getActions().get(actionType);

            if (capabilityAction instanceof AnsibleAction) {
                var awxCapabilityAction = (AnsibleAction) capabilityAction;
                return awxCapabilityAction;
            }
            else {
                throw new RuntimeException("'CapabilityActionType.deploy' of Deployment Capability '"
                        + capability.getName() + "' needs to be of type 'AwxCapabilityAction'");
            }
        }
        else {
            throw new RuntimeException("Deployment Capability '" + capability.getName() + "' has no 'CapabilityActionType.deploy'");
        }
    }

    protected AwxJobObserver runAwxCapabilityAction(AnsibleAction awxCapabilityAction,
                                                    JwtAuthenticationToken jwtAuthenticationToken,
                                                    ExtraVars extraVars,
                                                    JobGoal jobGoal,
                                                    IAwxJobObserverListener listner)
            throws SSLException {
        var jobTarget = JobTarget.SERVICE;
        var awxJobId = awxJobExecutor.executeJob(
                new AwxCredential(jwtAuthenticationToken),
                awxCapabilityAction.getRepo(), awxCapabilityAction.getRef(), awxCapabilityAction.getPlaybook(),
                extraVars);
        var awxJobObserver = awxJobObserverInitializer.initNewObserver(awxJobId, jobTarget, jobGoal, listner);

        return awxJobObserver;
    }

    protected ServiceHoster getServiceHoster(
            JwtAuthenticationToken jwtAuthenticationToken, UUID deploymentCapabilityServiceId)
            throws CapabilityServiceNotFoundException {
        var accessToken = jwtAuthenticationToken.getToken().getTokenValue();
        var resourceManagementClient = resourceManagementClientFactory.createWithBearerTokenAuth(accessToken);

        var serviceHosterFilter = new ServiceHosterFilter.Builder()
                .capabilityServiceId(deploymentCapabilityServiceId)
                .build();
        var serviceHosters = resourceManagementClient.providers().getServiceHosters(serviceHosterFilter);

        if (!serviceHosters.isEmpty()) {
            return serviceHosters.get(0);
        }

        throw new CapabilityServiceNotFoundException(deploymentCapabilityServiceId);
    }
}

