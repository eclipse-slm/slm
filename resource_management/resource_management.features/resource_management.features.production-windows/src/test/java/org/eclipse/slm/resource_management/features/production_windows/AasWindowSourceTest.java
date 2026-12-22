package org.eclipse.slm.resource_management.features.production_windows;

import org.eclipse.digitaltwin.aas4j.v3.model.KeyTypes;
import org.eclipse.digitaltwin.aas4j.v3.model.SubmodelDescriptor;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultAssetAdministrationShellDescriptor;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultEndpoint;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultKey;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultProtocolInformation;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultReference;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultSubmodelDescriptor;
import org.eclipse.slm.aas.clients.shellregistry.AasRegistryClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AasWindowSourceTest {

    private static final UUID RESOURCE = UUID.fromString("6a48e94e-4a71-4744-885d-322818599209");
    private static final UUID OTHER_RESOURCE = UUID.fromString("0b0b0b0b-4a71-4744-885d-322818599209");
    private static final String SEMANTIC_ID = "urn:example:Calendar";
    private static final String ID = "urn:example:calendar:" + RESOURCE;
    private static final String PATH = "/submodels/" + b64(ID);

    private final AasRegistryClient registry = mock(AasRegistryClient.class);
    private final AasWindowSource source = source(Set.of("http://adapter:8080/mes", "https://slm.example.com:443/mes/"));

    private AasWindowSource source(Set<String> trustedServers) {
        return new AasWindowSource(this.registry, null, () -> null, trustedServers, Duration.ofSeconds(5));
    }

    private static String b64(String value) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    private static SubmodelDescriptor descriptor(String id, String href) {
        var builder = new DefaultSubmodelDescriptor.Builder().id(id).semanticId(new DefaultReference.Builder()
                .keys(new DefaultKey.Builder().type(KeyTypes.GLOBAL_REFERENCE).value(SEMANTIC_ID).build()).build());
        if (href != null) {
            builder.endpoints(List.of(new DefaultEndpoint.Builder()._interface("SUBMODEL-3.0").protocolInformation(
                    new DefaultProtocolInformation.Builder().href(href).build()).build()));
        }
        return builder.build();
    }

    private void registered(SubmodelDescriptor... descriptors) {
        when(this.registry.findShellDescriptor("Resource_" + RESOURCE)).thenReturn(Optional.of(
                new DefaultAssetAdministrationShellDescriptor.Builder().id("Resource_" + RESOURCE)
                        .submodelDescriptors(List.of(descriptors)).build()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://adapter:8080/mes", "https://SLM.example.com/mes", "https://slm.example.com:443/mes"})
    void trustsTheUrlOfTheSubmodelOnATrustedServer(String server) {
        assertThat(source.trustedHref(descriptor(ID, server + PATH))).isEqualTo(server + PATH);
        assertThat(source.trustedHref(descriptor(ID, server + PATH + "="))).isEqualTo(server + PATH + "=");
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://evil.example.org/mes", "http://adapter:9999/mes", "https://adapter:8080/mes",
            "http://user@adapter:8080/mes", "http://adapter:8080", "http://adapter:8080/other",
            // the AAS environment below the same public host: every user with write access can write there
            "https://slm.example.com/aas/environment", "https://slm.example.com/mes/../aas/environment",
            "https://slm.example.com/mes/%2e%2e/aas/environment", "not a url"})
    void refusesOtherServersAndPaths(String server) {
        assertThatThrownBy(() -> source.trustedHref(descriptor(ID, server + PATH)))
                .isInstanceOf(WindowSource.WindowSourceException.class).hasMessageContaining("trusted-submodel-servers");
    }

    @Test
    void refusesTheUrlOfAnotherSubmodelAndMissingEndpoints() {
        var other = "http://adapter:8080/mes/submodels/" + b64("urn:example:calendar:" + OTHER_RESOURCE);
        assertThatThrownBy(() -> source.trustedHref(descriptor(ID, other)))
                .isInstanceOf(WindowSource.WindowSourceException.class);
        assertThatThrownBy(() -> source.trustedHref(descriptor(ID, "http://adapter:8080/mes" + PATH + "?x=1")))
                .isInstanceOf(WindowSource.WindowSourceException.class);
        assertThatThrownBy(() -> source.trustedHref(descriptor(ID, null)))
                .isInstanceOf(WindowSource.WindowSourceException.class).hasMessageContaining("no endpoint");
    }

    @Test
    void trustsNoServerByDefault() {
        assertThatThrownBy(() -> source(Set.of("")).trustedHref(descriptor(ID, "http://aas-environment:8081" + PATH)))
                .isInstanceOf(WindowSource.WindowSourceException.class);
    }

    @Test
    void invalidTrustedServerFailsAtStartup() {
        assertThatThrownBy(() -> source(Set.of("adapter:8080/mes"))).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("adapter:8080/mes");
    }

    @Test
    void submodelOfAnotherResourceDoesNotCount() {
        registered(descriptor("urn:example:calendar:" + OTHER_RESOURCE, "http://adapter:8080/mes/x"));
        assertThatThrownBy(() -> source.findSubmodelOfResource(RESOURCE, SEMANTIC_ID))
                .isInstanceOf(WindowSource.WindowSourceException.class).hasMessageContaining("does not belong");

        registered(descriptor(ID, "http://adapter:8080/mes" + PATH));
        assertThat(source.findSubmodelOfResource(RESOURCE, SEMANTIC_ID)).isPresent();
    }

    @Test
    void secondSubmodelWithTheSemanticIdClosesTheWindow() {
        registered(descriptor(ID, "http://adapter:8080/mes" + PATH), descriptor("x-" + RESOURCE, "http://evil/x"));
        assertThatThrownBy(() -> source.findSubmodelOfResource(RESOURCE, SEMANTIC_ID))
                .isInstanceOf(WindowSource.WindowSourceException.class).hasMessageContaining("expected one");
    }
}
