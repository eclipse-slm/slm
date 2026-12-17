package org.eclipse.slm.service_management.features.service_deployment.impl.gates;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.stereotype.Component;

import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

/** Spring can only pick a constructor of a bean with several constructors if exactly one is marked @Autowired. */
class GatesWiringTest {

    @Test
    void beansWithSeveralConstructorsMarkOneAutowired() throws Exception {
        var scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(Component.class));
        var candidates = scanner.findCandidateComponents(getClass().getPackageName());
        assertThat(candidates).isNotEmpty();
        for (var candidate : candidates) {
            var type = Class.forName(candidate.getBeanClassName());
            var constructors = type.getDeclaredConstructors();
            if (constructors.length > 1) {
                assertThat(Arrays.stream(constructors).filter(c -> c.isAnnotationPresent(Autowired.class)).count())
                        .as(type.getSimpleName()).isEqualTo(1);
            }
        }
    }
}
