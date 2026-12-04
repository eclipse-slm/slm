package org.eclipse.slm.ansible_service.service.app.targets;

import org.eclipse.slm.ansible_service.api.model.AnsibleJobTargetDTO;
import feign.Request;
import feign.RetryableException;
import org.eclipse.slm.ansible_service.service.app.SilentHttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.cloud.openfeign.support.FeignHttpMessageConverters;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.loadbalancer.LoadBalancerClient;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;

import java.net.URI;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ExecutionTargetsClientFactoryTest {

    private final LoadBalancerClient loadBalancer = mock(LoadBalancerClient.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<FeignHttpMessageConverters> converters = mock(ObjectProvider.class);
    private final ExecutionTargetsClientFactory factory = new ExecutionTargetsClientFactory(loadBalancer, converters);

    private void instance(Map<String, String> metadata) {
        var instance = mock(ServiceInstance.class);
        when(instance.getUri()).thenReturn(URI.create("http://10.1.2.3:9010"));
        when(instance.getMetadata()).thenReturn(metadata);
        when(loadBalancer.choose("resource-management")).thenReturn(instance);
    }

    @Test
    void noInstanceFailsWithIllegalStateException() {
        assertThatThrownBy(() -> factory.create("jwt")).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("resource-management");
    }

    @Test
    void nullMetadataUsesDefaultContextPath() {
        instance(null);
        assertThat(factory.baseUrl()).isEqualTo("http://10.1.2.3:9010/resource-management/resources");
    }

    @Test
    void absentContextPathUsesDefaultContextPath() {
        instance(Map.of("other", "x"));
        assertThat(factory.baseUrl()).isEqualTo("http://10.1.2.3:9010/resource-management/resources");
    }

    @Test
    void customContextPathIsUsed() {
        instance(Map.of("contextPath", "/rm"));
        assertThat(factory.baseUrl()).isEqualTo("http://10.1.2.3:9010/rm/resources");
    }

    @Test
    void emptyContextPathMeansRoot() {
        var metadata = new HashMap<String, String>();
        metadata.put("contextPath", "");
        instance(metadata);
        assertThat(factory.baseUrl()).isEqualTo("http://10.1.2.3:9010/resources");
    }

    @Test
    void createBuildsClientForInstance() {
        instance(null);
        assertThat(factory.create("jwt")).isNotNull();
    }

    @Test
    void clientsUseBoundedTimeouts() {
        assertThat(ExecutionTargetsClientFactory.OPTIONS.connectTimeoutMillis()).isEqualTo(3_000);
        assertThat(ExecutionTargetsClientFactory.OPTIONS.readTimeoutMillis()).isEqualTo(15_000);
    }

    @Test
    void unansweredLookupFailsAfterTheReadTimeoutWithoutRetry() throws Exception {
        try (var server = new SilentHttpServer()) {
            var instance = mock(ServiceInstance.class);
            when(instance.getUri()).thenReturn(URI.create(server.url()));
            when(loadBalancer.choose("resource-management")).thenReturn(instance);
            List<HttpMessageConverter<?>> converterList = List.of(new JacksonJsonHttpMessageConverter());
            var feignConverters = mock(FeignHttpMessageConverters.class);
            when(feignConverters.getConverters()).thenReturn(converterList);
            var beanFactory = new DefaultListableBeanFactory();
            beanFactory.registerSingleton("feignHttpMessageConverters", feignConverters);
            ObjectProvider<FeignHttpMessageConverters> jackson = beanFactory.getBeanProvider(FeignHttpMessageConverters.class);
            var shortTimeouts = new ExecutionTargetsClientFactory(loadBalancer, jackson,
                    new Request.Options(1, TimeUnit.SECONDS, 1, TimeUnit.SECONDS, true));
            var api = shortTimeouts.create("jwt");

            var start = System.nanoTime();
            assertThatThrownBy(() -> api.resolve(new ExecutionTargetsRequest(List.of(AnsibleJobTargetDTO.of(UUID.randomUUID())), null, Set.of("ssh"))))
                    .isInstanceOf(RetryableException.class);
            var elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);

            assertThat(elapsedMillis).isBetween(900L, 5000L);
            assertThat(server.connections()).isEqualTo(1);
        }
    }
}
