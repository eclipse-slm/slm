package org.eclipse.slm.resource_management.features.capabilities;

import org.eclipse.slm.resource_management.common.actions.LegacyActionCheck;
import org.eclipse.slm.resource_management.common.actions.LegacyActionColumn;
import org.eclipse.slm.resource_management.features.capabilities.model.Capability;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Lets {@link LegacyActionCheck} scan the action definitions of all capability tables. */
@Configuration
public class CapabilityLegacyActionColumns {

    @Bean
    public LegacyActionColumn capabilityActionsColumn() {
        return new LegacyActionColumn(Capability.class, "actions");
    }
}
