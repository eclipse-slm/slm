package org.eclipse.slm.resource_management.features.capabilities.persistence;

import org.eclipse.slm.common.providedservices.ProvidedServicesParser;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ProvidedServicesConverterTest {

    private final ProvidedServicesConverter converter = new ProvidedServicesConverter();

    @Test
    void roundTripsThroughJson() throws Exception {
        var services = ProvidedServicesParser.parse(Map.of("version", 1, "services", List.of(Map.of(
                "name", "node_exporter",
                "interfaces", List.of(Map.of("id", "metrics", "protocol", "http", "port", 9100, "path", "/metrics",
                        "purposes", List.of("prometheus-metrics"), "security", "bearer"))))));

        var json = converter.convertToDatabaseColumn(services);

        assertThat(json).doesNotContain("hasInterfaces").contains("\"port\":9100");
        assertThat(converter.convertToEntityAttribute(json)).isEqualTo(services);
        assertThat(converter.convertToDatabaseColumn(null)).isNull();
        assertThat(converter.convertToEntityAttribute(null)).isNull();
    }
}
