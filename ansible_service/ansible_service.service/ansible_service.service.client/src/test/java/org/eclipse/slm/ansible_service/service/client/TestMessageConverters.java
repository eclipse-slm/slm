package org.eclipse.slm.ansible_service.service.client;

import org.mockito.Mockito;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.cloud.openfeign.support.FeignHttpMessageConverters;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

/**
 * Provides the {@link FeignHttpMessageConverters} the Feign clients expect, backed by a single Jackson converter.
 */
final class TestMessageConverters {

    private TestMessageConverters() {
    }

    static ObjectProvider<FeignHttpMessageConverters> jackson() {
        return jackson(JsonMapper.builder().build());
    }

    static ObjectProvider<FeignHttpMessageConverters> jackson(JsonMapper jsonMapper) {
        List<HttpMessageConverter<?>> converterList = List.of(new JacksonJsonHttpMessageConverter(jsonMapper));
        var converters = Mockito.mock(FeignHttpMessageConverters.class);
        Mockito.when(converters.getConverters()).thenReturn(converterList);
        var beanFactory = new DefaultListableBeanFactory();
        beanFactory.registerSingleton("feignHttpMessageConverters", converters);
        return beanFactory.getBeanProvider(FeignHttpMessageConverters.class);
    }
}
