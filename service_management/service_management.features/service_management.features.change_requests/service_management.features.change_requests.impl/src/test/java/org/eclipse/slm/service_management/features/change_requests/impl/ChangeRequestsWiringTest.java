package org.eclipse.slm.service_management.features.change_requests.impl;

import org.eclipse.slm.service_management.features.change_requests.api.guard.ChangeControlGuard;
import org.eclipse.slm.resource_management.service.client.ResourceManagementClientFactory;
import org.eclipse.slm.service_management.features.service_deployment.impl.deployment.ServiceOfferingOrderHandler;
import org.eclipse.slm.service_management.features.service_deployment.impl.jobs.ServiceJobRegistry;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancesHandler;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions.ServiceOfferingVersionHandler;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Creates every bean of this module the way Spring does in the application (constructor choice, qualifiers, optional
 * dependencies), with the beans of other modules mocked. Unit tests call the constructors themselves and do not see
 * wiring errors.
 */
@SpringJUnitConfig(ChangeRequestsWiringTest.Config.class)
class ChangeRequestsWiringTest {

    @Configuration
    @ComponentScan(basePackageClasses = ChangeRequestService.class,
            excludeFilters = @ComponentScan.Filter(type = FilterType.REGEX,
                    pattern = ".*(Test|IT|TestApplication)(\\$.*)?"))
    static class Config {

        @org.springframework.context.annotation.Bean
        java.util.function.Supplier<org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken>
                systemAuthenticationSupplier() {
            return () -> null;
        }
    }

    @MockitoBean ChangeRequestJpaRepository changeRequestJpaRepository;
    @MockitoBean ChangeControlSettingsJpaRepository changeControlSettingsJpaRepository;
    @MockitoBean ResourceChangeControlJpaRepository resourceChangeControlJpaRepository;
    @MockitoBean RiskClassJpaRepository riskClassJpaRepository;
    @MockitoBean RabbitTemplate rabbitTemplate;
    @MockitoBean org.eclipse.slm.common.keycloak.config.KeycloakAdminClient keycloakAdminClient;
    @MockitoBean ResourceManagementClientFactory resourceManagementClientFactory;
    @MockitoBean ServiceOfferingVersionHandler serviceOfferingVersionHandler;
    @MockitoBean ServiceOfferingOrderHandler serviceOfferingOrderHandler;
    @MockitoBean ServiceInstancesHandler serviceInstancesHandler;
    @MockitoBean ServiceJobRegistry serviceJobRegistry;
    @MockitoBean org.eclipse.slm.service_management.features.service_deployment.impl.deployment.ServiceOrderJpaRepository serviceOrderJpaRepository;

    @Autowired
    ApplicationContext context;

    @Test
    void allBeansOfTheModuleAreCreated() {
        assertThat(context.getBean(ChangeRequestService.class)).isNotNull();
        assertThat(context.getBean(ChangeControlGuard.class)).isNotNull();
        assertThat(context.getBean(ChangeRequestsRestController.class)).isNotNull();
        assertThat(context.getBean(ChangeManagementRestController.class)).isNotNull();
        assertThat(context.getBean(ChangeRequestChangeLogContextProvider.class)).isNotNull();
        assertThat(context.getBean(ChangeRequestNotifier.class)).isNotNull();
        assertThat(context.getBean(ServiceChangeRequestActionHandler.class)).isNotNull();
        assertThat(context.getBean(ChangeRequestWatchdog.class)).isNotNull();
        assertThat(context.getBean(ResourceChangeActionHandler.class)).isNotNull();
        assertThat(context.getBean(org.eclipse.slm.service_management.features.change_requests.api.spi.ServiceInstanceVersionHistory.class))
                .isInstanceOf(ServiceOrderVersionHistory.class);
    }
}
