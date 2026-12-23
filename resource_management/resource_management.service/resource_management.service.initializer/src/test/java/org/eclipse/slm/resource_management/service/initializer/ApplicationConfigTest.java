package org.eclipse.slm.resource_management.service.initializer;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.ClassPathResource;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ApplicationConfigTest {

    /**
     * The initializer has no database, so it excludes the auto-configurations that would set one up. Spring Boot
     * silently ignores an excluded class name that does not exist; since Spring Boot 4 moved the auto-configurations
     * into other packages, a stale name means the initializer fails to start with "Failed to configure a DataSource".
     */
    @Test
    void excludedAutoConfigurationsExist() {
        var factory = new YamlPropertiesFactoryBean();
        factory.setResources(new ClassPathResource("application.yml"));
        var properties = factory.getObject();

        var excluded = new ArrayList<String>();
        for (var i = 0; properties.containsKey("spring.autoconfigure.exclude[" + i + "]"); i++) {
            excluded.add(properties.getProperty("spring.autoconfigure.exclude[" + i + "]"));
        }
        assertFalse(excluded.isEmpty(), "spring.autoconfigure.exclude is expected to exclude the DataSource configuration");
        assertTrue(excluded.stream().anyMatch(name -> name.endsWith(".DataSourceAutoConfiguration")));

        List<String> missing = excluded.stream().filter(name -> {
            try {
                Class.forName(name);
                return false;
            } catch (ClassNotFoundException e) {
                return true;
            }
        }).toList();
        assertTrue(missing.isEmpty(), "Excluded auto-configurations that do not exist: " + missing);
    }
}
