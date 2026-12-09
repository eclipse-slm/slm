package org.eclipse.slm.resource_management.features.device_capabilities.jobs;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Enables the stale job check of {@link CapabilityJobServiceImpl#failStaleCapabilityJobs()}. */
@Configuration
@EnableScheduling
public class CapabilityJobSchedulingConfig {
}
