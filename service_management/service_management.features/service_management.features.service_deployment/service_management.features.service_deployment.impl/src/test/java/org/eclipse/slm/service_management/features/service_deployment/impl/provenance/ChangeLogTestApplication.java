package org.eclipse.slm.service_management.features.service_deployment.impl.provenance;

import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

@SpringBootConfiguration
@EnableAutoConfiguration
@EntityScan(basePackageClasses = ChangeLogEntryEntity.class)
@EnableJpaRepositories(basePackageClasses = ChangeLogEntryRepository.class)
public class ChangeLogTestApplication {}
