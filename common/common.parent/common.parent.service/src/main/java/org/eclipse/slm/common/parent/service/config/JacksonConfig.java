package org.eclipse.slm.common.parent.service.config;

import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.module.kotlin.KotlinFeature;
import tools.jackson.module.kotlin.KotlinModule;

/**
 * Jackson 3 configuration shared by all services.
 * <p>
 * Some defaults of Jackson 3 are stricter than those of Jackson 2. They are reverted here to keep the behaviour of
 * the REST APIs unchanged:
 * <ul>
 *     <li>The Kotlin module enables {@link KotlinFeature#StrictNullChecks}, which rejects {@code null} values inside
 *     collections of Kotlin data classes.</li>
 *     <li>{@link DeserializationFeature#FAIL_ON_NULL_FOR_PRIMITIVES} is enabled, which rejects requests that omit a
 *     primitive property (e.g. a {@code boolean} constructor parameter) instead of using its default value.</li>
 * </ul>
 * The customizer runs first so that its Kotlin module is registered before the auto-discovered default Kotlin module
 * (duplicate module registrations are ignored).
 */
@Configuration
public class JacksonConfig {

    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE + 10)
    JsonMapperBuilderCustomizer jackson2CompatibleDefaultsCustomizer() {
        return JacksonConfig::applyJackson2CompatibleDefaults;
    }

    /**
     * Applies the defaults described above, for mappers that are not created by Spring Boot (e.g. in tests).
     */
    public static JsonMapper.Builder applyJackson2CompatibleDefaults(JsonMapper.Builder builder) {
        return builder
                .addModule(new KotlinModule.Builder()
                        .disable(KotlinFeature.StrictNullChecks)
                        .build())
                .disable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES);
    }

}
