package org.eclipse.slm.resource_management.service.initializer;

import jakarta.annotation.PostConstruct;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class InitializerStartTest {

    /**
     * The initializers start a background thread that calls Resource Management through the Feign clients. Started in
     * {@code @PostConstruct}, that thread creates singletons of the application context while the main thread is still
     * refreshing it, and the refresh fails at random with "Could not register object ... under bean name ...". The
     * race cannot be reproduced reliably, so this test guards the cause: the init runs only once the application is
     * ready.
     */
    @ParameterizedTest
    @ValueSource(classes = {CapabilitiesInitializer.class, ProfilerInitializer.class})
    void initStartsWhenTheApplicationIsReady(Class<?> initializer) throws NoSuchMethodException {
        var init = initializer.getMethod("init");

        var listener = init.getAnnotation(EventListener.class);
        assertNotNull(listener, initializer.getSimpleName() + ".init() must be an ApplicationReadyEvent listener");
        assertArrayEquals(new Class<?>[]{ApplicationReadyEvent.class}, listener.value());

        assertFalse(Arrays.stream(initializer.getDeclaredMethods()).anyMatch(m -> m.isAnnotationPresent(PostConstruct.class)),
                initializer.getSimpleName() + " must not start anything in @PostConstruct");
    }
}
