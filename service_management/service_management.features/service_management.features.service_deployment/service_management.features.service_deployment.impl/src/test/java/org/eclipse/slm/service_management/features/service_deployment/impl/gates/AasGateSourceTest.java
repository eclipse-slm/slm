package org.eclipse.slm.service_management.features.service_deployment.impl.gates;

import org.eclipse.digitaltwin.aas4j.v3.model.SubmodelDescriptor;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultEndpoint;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultProtocolInformation;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultSubmodelDescriptor;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AasGateSourceTest {

    private final AasGateSource source = new AasGateSource(null, null, () -> null,
            AasGateSource.withHostOf(Set.of("aas-environment", "resource-management"),
                    "https://slm.example.com:443/service-management"), Duration.ofSeconds(5));

    private static SubmodelDescriptor descriptor(String href) {
        var builder = new DefaultSubmodelDescriptor.Builder().id("sm-1");
        if (href != null) {
            builder.endpoints(List.of(new DefaultEndpoint.Builder()._interface("SUBMODEL-3.0").protocolInformation(
                    new DefaultProtocolInformation.Builder().href(href).build()).build()));
        }
        return builder.build();
    }

    @Test
    void trustsInternalHostsAndThePublicHostOfTheSlm() {
        assertThat(source.trustedHref(descriptor("http://aas-environment:8081/aas/environment/submodels/eA")))
                .startsWith("http://aas-environment");
        assertThat(source.trustedHref(descriptor("https://SLM.example.com:443/aas/environment/submodels/eA")))
                .startsWith("https://SLM.example.com");
    }

    @Test
    void refusesOtherHostsAndMissingEndpoints() {
        assertThatThrownBy(() -> source.trustedHref(descriptor("http://evil.example.org/submodels/eA")))
                .isInstanceOf(GateAasSource.GateSourceException.class).hasMessageContaining("evil.example.org");
        assertThatThrownBy(() -> source.trustedHref(descriptor("not a url")))
                .isInstanceOf(GateAasSource.GateSourceException.class);
        assertThatThrownBy(() -> source.trustedHref(descriptor(null)))
                .isInstanceOf(GateAasSource.GateSourceException.class).hasMessageContaining("no endpoint");
    }

    @Test
    void invalidDeploymentUrlAddsNothing() {
        assertThat(AasGateSource.withHostOf(Set.of("a"), "::")).containsExactly("a");
        assertThat(AasGateSource.withHostOf(Set.of("a"), "")).containsExactly("a");
    }
}
