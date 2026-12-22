package org.eclipse.slm.resource_management.features.production_windows;

import org.springframework.boot.autoconfigure.SpringBootApplication;

/** Minimal Spring Boot config for the {@code @DataJpaTest}s (entities and repositories of this package only). */
@SpringBootApplication(scanBasePackages = "none")
@org.springframework.boot.persistence.autoconfigure.EntityScan(basePackageClasses = ProductionWindows.class)
@org.springframework.data.jpa.repository.config.EnableJpaRepositories(basePackageClasses = ProductionWindows.class)
public class ProductionWindowsTestApplication {
}
