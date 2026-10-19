package org.eclipse.slm.resource_management.common.actions;

import org.springframework.beans.BeansException;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactoryBean;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.stream.Stream;

/**
 * Makes every Spring Data JPA repository depend on {@link LegacyActionCheck}. The check itself only needs the
 * EntityManagerFactory and the DataSource, so it runs right after the schema update and before any bean that reads
 * capabilities or profilers through a repository (e.g. startup hooks), and long before the web server accepts the
 * POSTs of the resource_management initializer.
 */
@Component
public class LegacyActionCheckOrdering implements BeanFactoryPostProcessor {

    @Override
    public void postProcessBeanFactory(ConfigurableListableBeanFactory beanFactory) throws BeansException {
        if (!beanFactory.containsBeanDefinition(LegacyActionCheck.BEAN_NAME)) {
            return;
        }
        for (var beanName : beanFactory.getBeanDefinitionNames()) {
            var definition = beanFactory.getBeanDefinition(beanName);
            if (!JpaRepositoryFactoryBean.class.getName().equals(definition.getBeanClassName())) {
                continue;
            }
            var dependsOn = definition.getDependsOn() == null ? new String[0] : definition.getDependsOn();
            if (Arrays.asList(dependsOn).contains(LegacyActionCheck.BEAN_NAME)) {
                continue;
            }
            definition.setDependsOn(Stream.concat(Arrays.stream(dependsOn), Stream.of(LegacyActionCheck.BEAN_NAME))
                    .toArray(String[]::new));
        }
    }
}
