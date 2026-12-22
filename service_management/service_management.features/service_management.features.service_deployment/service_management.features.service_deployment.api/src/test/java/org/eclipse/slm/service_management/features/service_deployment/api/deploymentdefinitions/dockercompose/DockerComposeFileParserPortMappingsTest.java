package org.eclipse.slm.service_management.features.service_deployment.api.deploymentdefinitions.dockercompose;


import tools.jackson.core.JacksonException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.*;
import org.json.JSONException;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

@DisplayName("DockerComposeFileParser - Section 'services/{service}/ports'")
public class DockerComposeFileParserPortMappingsTest {

    @Nested
    @DisplayName("Parsing")
    public class Parsing {

    }

    @Nested
    @DisplayName("Service Options")
    public class ServiceOptions {
        @Test
        @DisplayName("Replace service options values for port mappings")
        public void replaceServiceOptionValuesForPortMappings() throws JSONException, JacksonException {
            //region Expected Results
            var expectedComposeFile = """
                        services:

                          service1:
                            image: testImage:latest
                            ports:
                              - "8080:8080"
                              - "7070:9090"

                          service2:
                            image: testImage2:latest
                            ports:
                              - "3333:4444"
                              - "5050:8080"
                    """;
            //endregion

            //region Test Input
            var incomingComposeFile = DockerComposeFileParser.parseComposeFile("""
                        version: '3'

                        services:

                          service1:
                            image: testImage:latest
                            ports:
                              - "8080:8080"
                              - "9090:9090"

                          service2:
                            image: testImage2:latest
                            ports:
                              - "4444:4444"
                              - "5050:8080"
                    """);
            var serviceOptionCategories = Arrays.asList(
                    new ServiceOptionCategory(0, "Test", Arrays.asList(
                            new ServiceOption("service1", "8080", "Port X", "",
                                    ServiceOptionType.PORT_MAPPING, "8080",
                                    ServiceOptionValueType.PORT, false, false),
                            new ServiceOption("service1", "9090", "Port Y", "",
                                    ServiceOptionType.PORT_MAPPING, "9090",
                                    ServiceOptionValueType.PORT, false, false),
                            new ServiceOption("service2", "4444", "Port Z", "",
                                    ServiceOptionType.PORT_MAPPING, "4444",
                                    ServiceOptionValueType.PORT, false, false)
                    ))
            );

            var serviceOptionValues = List.of(
                    new ServiceOptionValue("service1|8080", "8080"),
                    new ServiceOptionValue("service1|9090", "7070"),
                    new ServiceOptionValue("service2|4444", "3333"));
            //endregion

            var resultComposeFile = DockerComposeFileParser.replaceServiceOptionValuesForPortMappings(serviceOptionValues, incomingComposeFile);
            DockerComposeFileParserTestUtil.assertComposeFiles(expectedComposeFile, resultComposeFile);
        }

        @Test
        @DisplayName("Only the host port is replaced, in every syntax")
        public void replaceOnlyTheHostPort() {
            var composeFile = DockerComposeFileParser.parseComposeFile("""
                    services:
                      web:
                        image: web:1
                        ports:
                          - 127.0.0.1:8080:80
                          - "[::1]:9443:443"
                          - 53:53/udp
                          - 8000
                          - target: 9090
                            published: "9090"
                            host_ip: 127.0.0.1
                          - target: 514
                            published: 514
                            protocol: udp
                    """);

            DockerComposeFileParser.replaceServiceOptionValuesForPortMappings(List.of(
                    new ServiceOptionValue("web|80", 1),
                    new ServiceOptionValue("web|443", "2"),
                    new ServiceOptionValue("web|53/udp", "3"),
                    new ServiceOptionValue("web|8000", "4"),
                    new ServiceOptionValue("web|9090", "5"),
                    new ServiceOptionValue("web|514/udp", "6")), composeFile);

            Assertions.assertThat(composeFile.getServices().get("web").getPorts()).containsExactly(
                    "127.0.0.1:1:80", "[::1]:2:443", "3:53/udp", "4:8000",
                    Map.of("target", 9090, "published", "5", "host_ip", "127.0.0.1"),
                    Map.of("target", 514, "published", "6", "protocol", "udp"));
            Assertions.assertThat(DockerComposeFileParser.getServicePorts(composeFile)).containsExactly(1, 2, 3, 4, 5, 6);
        }
    }

    @Test
    @DisplayName("Service ports are the published host ports")
    public void servicePorts() {
        var composeFile = DockerComposeFileParser.parseComposeFile("""
                services:
                  web:
                    image: web:1
                    ports:
                      - 22:22
                      - 3000-3002:3000-3002
                      - 80
                      - "${WEB_PORT:-8080}:80"
                      - target: 443
                """);

        Assertions.assertThat(DockerComposeFileParser.getServicePorts(composeFile)).containsExactly(22, 3000, 3001, 3002);
    }
}
