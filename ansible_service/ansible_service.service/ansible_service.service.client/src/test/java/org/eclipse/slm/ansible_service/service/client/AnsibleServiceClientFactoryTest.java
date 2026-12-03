package org.eclipse.slm.ansible_service.service.client;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.cloud.openfeign.support.FeignHttpMessageConverters;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.loadbalancer.LoadBalancerClient;

import java.net.URI;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AnsibleServiceClientFactoryTest {

    private final LoadBalancerClient loadBalancer = mock(LoadBalancerClient.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<FeignHttpMessageConverters> converters = mock(ObjectProvider.class);
    private final AnsibleServiceClientFactory factory = new AnsibleServiceClientFactory(loadBalancer, converters);

    private void instance(Map<String, String> metadata) {
        var instance = mock(ServiceInstance.class);
        when(instance.getUri()).thenReturn(URI.create("http://10.1.2.3:9030"));
        when(instance.getMetadata()).thenReturn(metadata);
        when(loadBalancer.choose("ansible-service")).thenReturn(instance);
    }

    @Test
    void noInstanceFailsWithIllegalStateException() {
        assertThatThrownBy(() -> factory.create("jwt", () -> "svc")).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ansible-service");
        assertThatThrownBy(() -> factory.create("jwt", () -> "svc")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void contextPathFromMetadataIsUsed() {
        instance(Map.of("contextPath", "/as"));
        assertThat(factory.create("jwt", () -> "svc").getBaseUrl()).isEqualTo("http://10.1.2.3:9030/as");
    }

    @Test
    void absentContextPathUsesDefault() {
        instance(Map.of("version", "1"));
        assertThat(factory.create("jwt", () -> "svc").getBaseUrl()).isEqualTo("http://10.1.2.3:9030/ansible-service");
    }

    @Test
    void nullMetadataUsesDefault() {
        instance(null);
        assertThat(factory.baseUrl()).isEqualTo("http://10.1.2.3:9030/ansible-service");
    }

    @Test
    void clientWithServiceTokenUsesSameBaseUrl() {
        instance(Map.of("contextPath", "/ansible-service"));
        var client = factory.create("jwt", () -> "svc");
        assertThat(client.getBaseUrl()).isEqualTo("http://10.1.2.3:9030/ansible-service");
        assertThat(client.jobs()).isNotNull();
    }
}
