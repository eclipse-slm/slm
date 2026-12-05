package org.eclipse.slm.common.parent.client;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.http.converter.autoconfigure.ClientHttpMessageConvertersCustomizer;
import org.springframework.cloud.openfeign.support.FeignHttpMessageConverters;
import org.springframework.cloud.openfeign.support.HttpMessageConverterCustomizer;
import org.springframework.context.annotation.Bean;

/**
 * Provides the {@link FeignHttpMessageConverters} in the application context.
 * <p>
 * Since Spring Cloud OpenFeign 5 this bean is only defined in {@code FeignClientsConfiguration}, i.e. in the child
 * context of every {@code @FeignClient}, but no longer in the application context. The Feign clients that are built
 * manually (see {@link AbstractApiClient}) take it from the application context, and fail with
 * "No qualifying bean of type FeignHttpMessageConverters" as soon as they encode or decode a request without it.
 */
@AutoConfiguration
@ConditionalOnClass(FeignHttpMessageConverters.class)
public class FeignHttpMessageConvertersAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public FeignHttpMessageConverters feignHttpMessageConverters(
            ObjectProvider<ClientHttpMessageConvertersCustomizer> customizers,
            ObjectProvider<HttpMessageConverterCustomizer> cloudCustomizers) {
        return new FeignHttpMessageConverters(customizers, cloudCustomizers);
    }
}
