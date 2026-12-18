package org.eclipse.slm.service_management.service.app.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.web.ErrorProperties;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.io.ClassPathResource;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Error responses (409/400 from ResponseStatusException) must carry the reason. Spring Boot 4 only reads
 * spring.web.error.*; the old server.error.* keys are ignored, which hid the message from API clients.
 */
class ErrorResponseReasonTest {

    @Test
    void mainConfigurationIncludesMessageButNotStacktrace() throws Exception {
        var sources = new MutablePropertySources();
        new YamlPropertySourceLoader().load("main", new ClassPathResource("application.yml"))
                .forEach(sources::addLast);
        var properties = new Binder(ConfigurationPropertySources.from(sources))
                .bind("spring.web.error", ErrorProperties.class).get();

        assertEquals(ErrorProperties.IncludeAttribute.ALWAYS, properties.getIncludeMessage());
        assertEquals(ErrorProperties.IncludeAttribute.NEVER, properties.getIncludeStacktrace());
    }
}
