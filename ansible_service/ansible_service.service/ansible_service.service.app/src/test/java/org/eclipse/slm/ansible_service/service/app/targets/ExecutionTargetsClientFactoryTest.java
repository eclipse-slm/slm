package org.eclipse.slm.ansible_service.service.app.targets;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectFactory;
import org.springframework.boot.autoconfigure.http.HttpMessageConverters;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.loadbalancer.LoadBalancerClient;

import java.net.URI;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ExecutionTargetsClientFactoryTest {

    private final LoadBalancerClient loadBalancer = mock(LoadBalancerClient.class);
    @SuppressWarnings("unchecked")
    private final ObjectFactory<HttpMessageConverters> converters = mock(ObjectFactory.class);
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
}
