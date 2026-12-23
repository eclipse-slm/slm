package org.eclipse.slm.resource_management.features.capabilities.query;

import org.eclipse.slm.common.access.AccessControlService;
import org.eclipse.slm.resource_management.common.location.LocationHandler;
import org.eclipse.slm.resource_management.common.resources.query.ResourceQueryExtension;
import org.eclipse.slm.resource_management.common.resources.query.ResourceQueryExtensions;
import org.eclipse.slm.resource_management.common.resources.query.ResourceQueryService;
import org.eclipse.slm.resource_management.features.capabilities.CapabilitiesManager;
import org.eclipse.slm.resource_management.features.capabilities.persistence.CapabilityServicePersistenceMapper;
import org.eclipse.slm.resource_management.features.capabilities.persistence.CapabilityServiceQueryService;
import org.eclipse.slm.resource_management.features.capabilities.persistence.ClusterCapabilityServicePersistence;
import org.eclipse.slm.resource_management.features.capabilities.persistence.DeviceCapabilityServicePersistence;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

import javax.sql.DataSource;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/** The tables of the resources, their policies and capabilities, and the services that query them. */
@SpringBootConfiguration
@EnableAutoConfiguration
@EntityScan(basePackages = {"org.eclipse.slm.common.access", "org.eclipse.slm.resource_management.common",
        "org.eclipse.slm.resource_management.features.capabilities"})
@EnableJpaRepositories(basePackages = {"org.eclipse.slm.common.access", "org.eclipse.slm.resource_management.common",
        "org.eclipse.slm.resource_management.features.capabilities"})
@Import({AccessControlService.class, LocationHandler.class, ResourceQueryService.class, ResourceQueryExtensions.class, CapabilitiesManager.class,
        CapabilityServiceQueryService.class, CapabilityServicePersistenceMapper.class,
        ClusterCapabilityServicePersistence.class, DeviceCapabilityServicePersistence.class})
public class TestApplication {

    /** Number of SQL statements since the last reset. */
    static final AtomicInteger STATEMENTS = new AtomicInteger();

    /** Devices without a row or without stars are not rated. */
    @Bean
    static ResourceQueryExtension ratingExtension() {
        return new ResourceQueryExtension("rating", "test_device_rating", Map.of("stars", "rating.stars"),
                List.of(new ResourceQueryExtension.Filter("grade",
                        "CASE WHEN rating.stars IS NULL THEN 'UNRATED' WHEN rating.stars >= 3 THEN 'GOOD' ELSE 'BAD' END",
                        List.of("GOOD", "BAD", "UNRATED"))));
    }

    @Bean
    static BeanPostProcessor countStatements() {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String name) {
                return bean instanceof DataSource dataSource ? proxy(DataSource.class, dataSource) : bean;
            }
        };
    }

    private static <T> T proxy(Class<T> type, T target) {
        return type.cast(Proxy.newProxyInstance(TestApplication.class.getClassLoader(), new Class<?>[]{type},
                (self, method, args) -> {
                    try {
                        if (method.getName().equals("prepareStatement") || method.getName().equals("createStatement")) {
                            STATEMENTS.incrementAndGet();
                        }
                        var result = method.invoke(target, args);
                        return result instanceof Connection connection && method.getName().equals("getConnection")
                                ? proxy(Connection.class, connection) : result;
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                }));
    }
}
