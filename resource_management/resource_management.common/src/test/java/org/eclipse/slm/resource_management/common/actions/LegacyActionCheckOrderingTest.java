package org.eclipse.slm.resource_management.common.actions;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.beans.factory.support.RootBeanDefinition;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactoryBean;

import static org.assertj.core.api.Assertions.assertThat;

class LegacyActionCheckOrderingTest {

    @Test
    void jpaRepositoriesDependOnTheCheck() {
        var beanFactory = new DefaultListableBeanFactory();
        beanFactory.registerBeanDefinition(LegacyActionCheck.BEAN_NAME, new RootBeanDefinition(Object.class));
        var repository = new RootBeanDefinition(JpaRepositoryFactoryBean.class);
        repository.setDependsOn("somethingElse");
        beanFactory.registerBeanDefinition("capabilityJpaRepository", repository);
        beanFactory.registerBeanDefinition("otherBean", new RootBeanDefinition(String.class));

        new LegacyActionCheckOrdering().postProcessBeanFactory(beanFactory);

        assertThat(beanFactory.getBeanDefinition("capabilityJpaRepository").getDependsOn())
                .containsExactly("somethingElse", LegacyActionCheck.BEAN_NAME);
        assertThat(beanFactory.getBeanDefinition("otherBean").getDependsOn()).isNull();
    }

    @Test
    void doesNothingWithoutTheCheckBean() {
        var beanFactory = new DefaultListableBeanFactory();
        beanFactory.registerBeanDefinition("capabilityJpaRepository", new RootBeanDefinition(JpaRepositoryFactoryBean.class));

        new LegacyActionCheckOrdering().postProcessBeanFactory(beanFactory);

        assertThat(beanFactory.getBeanDefinition("capabilityJpaRepository").getDependsOn()).isNull();
    }
}
