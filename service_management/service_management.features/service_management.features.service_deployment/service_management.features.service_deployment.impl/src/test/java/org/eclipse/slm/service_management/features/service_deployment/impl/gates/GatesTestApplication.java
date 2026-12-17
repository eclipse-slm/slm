package org.eclipse.slm.service_management.features.service_deployment.impl.gates;

import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

/** Minimal Spring Boot config for the {@code @DataJpaTest}s of the job gates (entities and repositories only). */
@SpringBootApplication(scanBasePackages = "none")
@EntityScan(basePackages = "org.eclipse.slm.service_management.features.service_deployment.api.gates")
@EnableJpaRepositories(basePackageClasses = GatedServiceJobJpaRepository.class,
        includeFilters = @ComponentScan.Filter(type = FilterType.REGEX, pattern = ".*(JobGate|GatedServiceJob).*JpaRepository"))
public class GatesTestApplication {}
