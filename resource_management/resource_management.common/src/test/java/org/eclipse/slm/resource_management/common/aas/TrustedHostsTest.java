package org.eclipse.slm.resource_management.common.aas;

import org.eclipse.digitaltwin.aas4j.v3.model.Endpoint;
import org.eclipse.digitaltwin.aas4j.v3.model.SubmodelDescriptor;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultEndpoint;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultProtocolInformation;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultSubmodelDescriptor;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

class TrustedHostsTest {

    private final TrustedHosts hosts = new TrustedHosts("https://slm.example/resource-management",
            "aas-environment", " facade:8443 ", "", "*.plant.example");

    private static SubmodelDescriptor descriptor(String... urls) {
        return new DefaultSubmodelDescriptor.Builder().id("sm").endpoints(Arrays.stream(urls)
                .map(url -> (Endpoint) new DefaultEndpoint.Builder()._interface("SUBMODEL-3.0")
                        .protocolInformation(new DefaultProtocolInformation.Builder().href(url).build()).build())
                .toList()).build();
    }

    @Test
    void ownAndConfiguredHostsAreTrusted() {
        assertThat(hosts.trusts(descriptor("https://slm.example/wazuh/submodels/x"))).isTrue();
        assertThat(hosts.trusts(descriptor("https://SLM.example:443/wazuh/submodels/x"))).isTrue();
        assertThat(hosts.trusts(descriptor("http://aas-environment:8081/submodels/x"))).isTrue();
        assertThat(hosts.trusts(descriptor("https://plc.plant.example/submodels/x"))).isTrue();
    }

    @Test
    void otherHostsAndUnreadableUrlsAreNot() {
        assertThat(hosts.trusts(descriptor("https://slm.example.evil/submodels/x"))).isFalse();
        assertThat(hosts.trusts(descriptor("https://slm.example@evil.example/submodels/x"))).isFalse();
        assertThat(hosts.trusts(descriptor("not a url"))).isFalse();
        assertThat(hosts.trusts(descriptor((String) null))).isFalse();
        assertThat(hosts.trusts(descriptor())).isFalse();
    }

    @Test
    void aGivenPortHasToMatch() {
        assertThat(hosts.trusts(descriptor("https://facade:8443/submodels/x"))).isTrue();
        assertThat(hosts.trusts(descriptor("https://facade:9000/submodels/x"))).isFalse();
        assertThat(hosts.trusts(descriptor("https://facade/submodels/x"))).isFalse();
    }

    @Test
    void everyEndpointHasToBeTrusted() {
        assertThat(hosts.trusts(descriptor("https://slm.example/submodels/x", "https://evil.example/submodels/x"))).isFalse();
        assertThat(hosts.trusts(descriptor("https://slm.example/submodels/x", "http://aas-environment/submodels/x"))).isTrue();
    }
}
