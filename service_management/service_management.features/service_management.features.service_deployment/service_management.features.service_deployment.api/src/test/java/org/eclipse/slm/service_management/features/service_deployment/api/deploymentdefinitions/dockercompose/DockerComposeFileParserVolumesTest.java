package org.eclipse.slm.service_management.features.service_deployment.api.deploymentdefinitions.dockercompose;


import tools.jackson.core.JacksonException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionValue;
import org.json.JSONException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("DockerComposeFileParser - Section 'services/{service}/volumes'")
public class DockerComposeFileParserVolumesTest {

    @Nested
    @DisplayName("Parsing")
    public class Parsing {

        @Test
        @DisplayName("Parse volumes with short syntax")
        public void parseVolumesWithShortSyntax() throws JacksonException {
            var composeFile = """
                    version: "3"

                    services:
                      test-service:
                        image: "test-image:1.0.0"
                        volumes:
                          - /opt/data:/var/lib/mysql
                          - /var/lib/mysql
                          - ~/configs:/etc/configs/:ro
                          - datavolume:/var/lib/mysql
                    """;

            var parsedVolumes = DockerComposeFileParser.parseComposeFile(composeFile).getServices().get("test-service").getVolumes();

            assertThat(parsedVolumes).containsExactly("/opt/data:/var/lib/mysql", "/var/lib/mysql",
                    "~/configs:/etc/configs/:ro", "datavolume:/var/lib/mysql");
        }

        @Test
        @DisplayName("Parse volumes with long syntax")
        public void parseVolumesWithLongSyntax() throws JacksonException {
            var composeFile = """
                    version: "3"

                    services:
                      test-service:
                        image: "test-image:1.0.0"
                        volumes:
                          - type: bind
                            source: /opt/data
                            target: /var/lib/mysql
                          - type: volume
                            source: mydata
                            target: /data
                            volume:
                              nocopy: true
                          - type: bind
                            source: ./static
                            target: /opt/app/static
                            bind:
                              propagation: "asdasd"
                          - type: tmpfs
                            target: /tmp
                            tmpfs:
                              size: 1000000
                    """;

            var parsedVolumes = DockerComposeFileParser.parseComposeFile(composeFile).getServices().get("test-service").getVolumes();

            assertThat(parsedVolumes).containsExactly(
                    Map.of("type", "bind", "source", "/opt/data", "target", "/var/lib/mysql"),
                    Map.of("type", "volume", "source", "mydata", "target", "/data", "volume", Map.of("nocopy", true)),
                    Map.of("type", "bind", "source", "./static", "target", "/opt/app/static",
                            "bind", Map.of("propagation", "asdasd")),
                    Map.of("type", "tmpfs", "target", "/tmp", "tmpfs", Map.of("size", 1000000)));
        }
    }

    @Nested
    @DisplayName("Service Options")
    public class ServiceOptions {
        @Test
        @DisplayName("Replace service option values for volumes")
        public void replaceServiceOptionValuesForVolumes() throws JSONException, JacksonException {
            //region Expected Results
            var expectedComposeFile = """
                        services:

                          service1:
                            volumes:
                              - /my/custom/path/from/option:/var/lib/data
                              - my_custom_volume:/var/lib/config

                          service2:
                            volumes:
                              - my_custom_volume2:/var/lib/config
                              - /service/config:/etc/service/config
                    """;
            //endregion

            //region Test Input
            var incomingComposeFile = DockerComposeFileParser.parseComposeFile("""
                        version: '3'

                        services:

                          service1:
                            image: testImage:latest
                            volumes:
                              - /my/path/volume:/var/lib/data
                              - my_named_volume:/var/lib/config

                          service2:
                            image: testImage2:latest
                            volumes:
                              - my_service2_volume:/var/lib/config
                              - /service/config:/etc/service/config
                    """);

            var serviceOptionValues = List.of(
                    new ServiceOptionValue("service1|/var/lib/data", "/my/custom/path/from/option"),
                    new ServiceOptionValue("service1|/var/lib/config", "my_custom_volume"),
                    new ServiceOptionValue("service2|/var/lib/config", "my_custom_volume2"));
            //endregion

            var resultComposeFile = DockerComposeFileParser.replaceServiceOptionValuesForVolumes(serviceOptionValues, incomingComposeFile);
            DockerComposeFileParserTestUtil.assertComposeFiles(expectedComposeFile, resultComposeFile);
        }

        @Test
        @DisplayName("Only the source is replaced, access mode and options stay")
        public void replaceOnlyTheSource() {
            var composeFile = DockerComposeFileParser.parseComposeFile("""
                    services:
                      web:
                        image: web:1
                        volumes:
                          - /etc/app:/config:ro
                          - type: volume
                            source: data
                            target: /data
                            read_only: true
                            volume:
                              nocopy: true
                          - type: volume
                            source: logs
                            target: /logs
                            volume:
                              nocopy: true
                    """);

            DockerComposeFileParser.replaceServiceOptionValuesForVolumes(List.of(
                    new ServiceOptionValue("web|/config", "/srv/config"),
                    new ServiceOptionValue("web|/data", "other-data"),
                    new ServiceOptionValue("web|/logs", "/var/log/app")), composeFile);

            assertThat(composeFile.getServices().get("web").getVolumes()).containsExactly(
                    "/srv/config:/config:ro",
                    Map.of("type", "volume", "source", "other-data", "target", "/data", "read_only", true,
                            "volume", Map.of("nocopy", true)),
                    Map.of("type", "bind", "source", "/var/log/app", "target", "/logs"));
        }
    }
}
