package org.eclipse.slm.service_management.features.service_deployment.impl.jobs;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Enables the stale entry cleanup of the {@link ServiceJobRegistry}. */
@Configuration
@EnableScheduling
public class ServiceJobSchedulingConfig {
}
