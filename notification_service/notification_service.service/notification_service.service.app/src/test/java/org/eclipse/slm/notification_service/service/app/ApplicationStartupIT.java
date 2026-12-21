package org.eclipse.slm.notification_service.service.app;

import org.eclipse.slm.common.startup.test.StartupTest;
import org.eclipse.slm.common.startup.test.StartupTestSupport;
import org.eclipse.slm.common.startup.test.StartupTestSupport.Component;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Starts the real {@link Application}: all beans of the service against the surroundings of
 * {@link StartupTestSupport}. Fails if the service cannot start, e.g. ambiguous constructors, missing beans, wrong
 * wiring or a schema error.
 */
@StartupTest(classes = Application.class)
class ApplicationStartupIT {

    static final StartupTestSupport.Environment ENV = StartupTestSupport.start("notification_service",
            "notification-service", Component.DATABASE, Component.RABBITMQ);

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        ENV.register(registry);
    }

    @Autowired ApplicationContext context;

    @Test
    void applicationStarts() {
        assertThat(context.getBeanDefinitionCount()).isGreaterThan(50);
    }
}
