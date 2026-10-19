package org.eclipse.slm.resource_management.features.capabilities;

import org.eclipse.slm.resource_management.common.actions.LegacyActionCheck;
import org.eclipse.slm.resource_management.common.actions.LegacyActionCheckOrdering;
import org.eclipse.slm.resource_management.features.capabilities.persistence.CapabilityJpaRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;

import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

/** The check is wired into a real JPA context and every repository waits for it. */
@DataJpaTest
@ActiveProfiles("test")
@EnableAutoConfiguration
@ContextConfiguration(classes = {CapabilityJpaRepository.class})
@Import({LegacyActionCheck.class, LegacyActionCheckOrdering.class, CapabilityLegacyActionColumns.class})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class LegacyActionCheckContextTest {

    @Autowired
    private ConfigurableListableBeanFactory beanFactory;

    @Autowired
    private LegacyActionCheck legacyActionCheck;

    @Test
    void repositoriesDependOnTheCheck() {
        var repositoryBeanNames = Arrays.stream(beanFactory.getBeanNamesForType(CapabilityJpaRepository.class))
                .map(name -> name.startsWith("&") ? name.substring(1) : name)
                .toList();

        assertThat(repositoryBeanNames).isNotEmpty();
        repositoryBeanNames.forEach(name -> assertThat(beanFactory.getBeanDefinition(name).getDependsOn())
                .contains(LegacyActionCheck.BEAN_NAME));
        assertThat(beanFactory.containsBean(LegacyActionCheck.BEAN_NAME)).isTrue();
        assertThat(legacyActionCheck.resolveTargets()).hasSize(2);
    }
}
