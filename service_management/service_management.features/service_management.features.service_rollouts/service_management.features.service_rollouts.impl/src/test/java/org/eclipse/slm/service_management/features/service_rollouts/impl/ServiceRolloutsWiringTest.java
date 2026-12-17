package org.eclipse.slm.service_management.features.service_rollouts.impl;

import org.eclipse.slm.service_management.features.change_requests.api.spi.AgentRecognizer;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ChangeRequestActionHandler;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ChangeRequestCompletion;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ChangeRequestExecutions;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ChangeRequestProposals;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ChangeRequestQueries;
import org.eclipse.slm.service_management.features.service_deployment.impl.deployment.ServiceOrderJpaRepository;
import org.eclipse.slm.service_management.features.service_deployment.impl.jobs.ServiceJobRegistry;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancesHandler;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferings.ServiceOfferingHandler;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Creates every bean of this module the way Spring does in the application (constructor choice, optional
 * dependencies), with the beans of other modules mocked. Unit tests call the constructors themselves and do not see
 * wiring errors.
 */
@SpringJUnitConfig(ServiceRolloutsWiringTest.Config.class)
class ServiceRolloutsWiringTest {

    @Configuration
    @ComponentScan(basePackageClasses = ServiceRolloutHandler.class,
            excludeFilters = @ComponentScan.Filter(type = FilterType.REGEX,
                    pattern = ".*(Test|IT|TestApplication|Fixture)(\\$.*)?"))
    static class Config {
    }

    @MockitoBean ServiceRolloutJpaRepository serviceRolloutJpaRepository;
    @MockitoBean ServiceInstancesHandler serviceInstancesHandler;
    @MockitoBean ServiceOfferingHandler serviceOfferingHandler;
    @MockitoBean ServiceJobRegistry serviceJobRegistry;
    @MockitoBean ServiceOrderJpaRepository serviceOrderJpaRepository;
    @MockitoBean ChangeRequestProposals changeRequestProposals;
    @MockitoBean ChangeRequestCompletion changeRequestCompletion;
    @MockitoBean ChangeRequestExecutions changeRequestExecutions;
    @MockitoBean ChangeRequestQueries changeRequestQueries;
    @MockitoBean AgentRecognizer agentRecognizer;
    @MockitoBean org.eclipse.slm.service_management.features.service_deployment.impl.gates.GatedServiceJobJpaRepository gatedServiceJobJpaRepository;
    @MockitoBean org.eclipse.slm.service_management.features.service_deployment.impl.gates.JobGateService jobGateService;
    @MockitoBean org.eclipse.slm.service_management.features.service_deployment.impl.dependencies.OfferingDependencyChecker offeringDependencyChecker;

    @Autowired
    ApplicationContext context;

    @Test
    void allBeansOfTheModuleAreCreated() {
        assertThat(context.getBean(ServiceRolloutPlanner.class)).isNotNull();
        assertThat(context.getBean(ServiceRolloutHandler.class)).isNotNull();
        assertThat(context.getBean(ServiceRolloutExecutor.class)).isNotNull();
        assertThat(context.getBean(ServiceRolloutsRestController.class)).isNotNull();
        assertThat(context.getBean(ServiceRolloutGates.class)).isNotNull();
        assertThat(context.getBean(ServiceRolloutTargetVerification.class))
                .isInstanceOf(ServiceOrderTargetVerification.class);
        assertThat(context.getBeansOfType(ChangeRequestActionHandler.class).values()).singleElement()
                .isInstanceOf(ServiceRolloutChangeRequestActionHandler.class);
    }

    @Test
    void thePlannerUsesTheAgentNotionOfTheChangeManagement() {
        var planner = context.getBean(ServiceRolloutPlanner.class);
        var auth = new org.springframework.security.authentication.TestingAuthenticationToken("device", null);
        org.mockito.Mockito.when(agentRecognizer.isAgent(auth)).thenReturn(true);
        assertThat(planner.isAgent(auth)).isTrue();
    }
}
