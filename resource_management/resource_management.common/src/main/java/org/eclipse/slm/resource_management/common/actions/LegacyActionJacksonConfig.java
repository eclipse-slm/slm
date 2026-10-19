package org.eclipse.slm.resource_management.common.actions;

import org.springframework.boot.autoconfigure.jackson.Jackson2ObjectMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Registers {@link LegacyActionTypeProblemHandler} on the Spring-managed ObjectMapper (REST requests). */
@Configuration
public class LegacyActionJacksonConfig {

    @Bean
    public Jackson2ObjectMapperBuilderCustomizer legacyActionTypeProblemHandlerCustomizer() {
        return builder -> builder.postConfigurer(objectMapper -> objectMapper.addHandler(new LegacyActionTypeProblemHandler()));
    }
}
