package org.eclipse.slm.common.parent.client;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.cloud.openfeign.support.FeignHttpMessageConverters;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;

class FeignHttpMessageConvertersAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(FeignHttpMessageConvertersAutoConfiguration.class));

    @Test
    void providesFeignHttpMessageConvertersInTheApplicationContext() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(FeignHttpMessageConverters.class);
            assertThat(context.getBean(FeignHttpMessageConverters.class).getConverters()).isNotEmpty();
        });
    }

    @Test
    void usesTheApplicationsOwnBeanIfPresent() {
        contextRunner.withUserConfiguration(OwnConverters.class).run(context -> {
            assertThat(context).hasSingleBean(FeignHttpMessageConverters.class);
            assertThat(context.getBean(FeignHttpMessageConverters.class))
                    .isSameAs(context.getBean(OwnConverters.class).converters);
        });
    }

    @Configuration(proxyBeanMethods = false)
    static class OwnConverters {
        final FeignHttpMessageConverters converters = new FeignHttpMessageConverters(
                new org.springframework.beans.factory.support.DefaultListableBeanFactory().getBeanProvider(
                        org.springframework.boot.http.converter.autoconfigure.ClientHttpMessageConvertersCustomizer.class),
                new org.springframework.beans.factory.support.DefaultListableBeanFactory().getBeanProvider(
                        org.springframework.cloud.openfeign.support.HttpMessageConverterCustomizer.class));

        @Bean
        FeignHttpMessageConverters ownFeignHttpMessageConverters() {
            return converters;
        }
    }
}
