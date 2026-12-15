package org.eclipse.slm.service_management.features.change_requests.impl;

import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

/** Minimal configuration for the {@code @DataJpaTest}s of this package (entities and repositories only). */
@SpringBootApplication(scanBasePackages = "none")
@EntityScan(basePackageClasses = ChangeRequestEntity.class)
@EnableJpaRepositories(basePackageClasses = ChangeRequestJpaRepository.class)
public class TestApplication {
}
