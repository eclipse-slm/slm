package org.eclipse.slm.resource_management.features.profiler;

import org.eclipse.slm.resource_management.common.actions.LegacyActionCheck;
import org.eclipse.slm.resource_management.common.actions.LegacyActionColumn;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Lets {@link LegacyActionCheck} scan the action definitions of the profiler table. */
@Configuration
public class ProfilerLegacyActionColumns {

    @Bean
    public LegacyActionColumn profilerActionColumn() {
        return new LegacyActionColumn(Profiler.class, "action");
    }
}
