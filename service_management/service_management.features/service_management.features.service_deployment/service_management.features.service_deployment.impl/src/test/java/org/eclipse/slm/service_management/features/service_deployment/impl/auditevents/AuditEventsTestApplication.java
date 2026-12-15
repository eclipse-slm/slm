package org.eclipse.slm.service_management.features.service_deployment.impl.auditevents;

import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

/** Minimal Spring Boot config for the {@code @DataJpaTest}s in this package. */
@SpringBootApplication(scanBasePackages = "org.eclipse.slm.service_management.features.service_deployment.impl.auditevents.none")
@EntityScan(basePackageClasses = DeviceAuditEventEntity.class)
@EnableJpaRepositories(basePackageClasses = DeviceAuditEventJpaRepository.class)
public class AuditEventsTestApplication {}
