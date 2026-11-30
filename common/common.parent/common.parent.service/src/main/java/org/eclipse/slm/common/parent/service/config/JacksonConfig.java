package org.eclipse.slm.common.parent.service.config;

import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import tools.jackson.module.kotlin.KotlinFeature;
import tools.jackson.module.kotlin.KotlinModule;

/**
 * Jackson 3 configuration shared by all services.
 * <p>
 * The Kotlin module of Jackson 3 enables {@link KotlinFeature#StrictNullChecks} by default, which rejects
 * {@code null} values inside collections of Kotlin data classes. Jackson 2 did not do that, so it is disabled here
 * to keep the behaviour of the REST APIs unchanged.
 * <p>
 * The customizer runs first so that this module is registered before the auto-discovered default Kotlin module
 * (duplicate module registrations are ignored).
 */
@Configuration
public class JacksonConfig {

    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE + 10)
    JsonMapperBuilderCustomizer kotlinStrictNullChecksDisabledCustomizer() {
        return builder -> builder.addModule(new KotlinModule.Builder()
                .disable(KotlinFeature.StrictNullChecks)
                .build());
    }

}
