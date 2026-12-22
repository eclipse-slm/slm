package org.eclipse.slm.service_management.features.service_deployment.api.deploymentdefinitions.dockercompose;

import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.docker.compose.DockerComposeDeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionValue;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;
import org.yaml.snakeyaml.Yaml;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("DockerComposeFileParser - Fields and spellings passed on unchanged")
public class DockerComposeFileParserPassthroughTest {

    /** Strict: also fails for fields that are in the result but not expected. */
    private static void assertDeployable(String expectedYaml, DockerComposeFile actual) throws Exception {
        var expected = JsonMapper.builder().build().writeValueAsString((Object) new Yaml().load(expectedYaml));
        JSONAssert.assertEquals(expected, actual.toJsonString(), JSONCompareMode.STRICT);
        // The job variables are serialized with a mapper of the client
        JSONAssert.assertEquals(expected, JsonMapper.builder().build().writeValueAsString(actual), JSONCompareMode.STRICT);
    }

    @Test
    @DisplayName("Everything but the project name, version and container names is passed on")
    public void passesOnAllFields() throws Exception {
        var content = """
                services:
                  init:
                    image: controller:1
                    user: "0:0"
                    entrypoint: ["sh", "-c", "test -f /params/p.json || cp /etc/app/p.json /params/p.json"]
                    configs:
                      - source: defaults
                        target: /etc/app/p.json
                        mode: 288
                    volumes:
                      - params:/params
                    restart: "no"
                  controller:
                    image: controller:1
                    build:
                      context: .
                      args: [A=1]
                    pull_policy: always
                    user: "10001"
                    read_only: true
                    cap_drop: [ALL]
                    cap_add: [NET_BIND_SERVICE]
                    security_opt: ["no-new-privileges:true"]
                    privileged: false
                    devices: [/dev/ttyUSB0]
                    mem_limit: 256m
                    tmpfs: /tmp
                    network_mode: host
                    depends_on:
                      init:
                        condition: service_completed_successfully
                        restart: true
                        required: false
                    networks:
                      - default
                      - internal
                    command: ["--config", "/etc/app/app.toml"]
                    entrypoint: []
                    extra_hosts:
                      somehost: 162.242.195.82
                    secrets: [token]
                    healthcheck:
                      test: ["CMD", "true"]
                      retries: 3
                    logging:
                      driver: json-file
                    deploy:
                      resources:
                        limits:
                          cpus: "0.50"
                    x-note: anything
                networks:
                  internal:
                    name: internal
                    internal: true
                  default:
                volumes:
                  params:
                    driver: local
                configs:
                  defaults:
                    content: |
                      { "speed": 50, "template": "{{ value }}" }
                secrets:
                  token:
                    environment: TOKEN
                x-common:
                  a: 1
                """;

        assertDeployable(content, DockerComposeFileParser.parseComposeFile(content));
    }

    @Test
    @DisplayName("Project name, version and container names are not passed on")
    public void leavesOutFieldsManagedByServiceManagement() throws Exception {
        assertDeployable("services: {web: {image: 'web:1'}}", DockerComposeFileParser.parseComposeFile("""
                name: my-project
                version: "3"
                services:
                  web:
                    image: web:1
                    container_name: web
                """));
    }

    @Test
    @DisplayName("Short spellings")
    public void acceptsShortSpellings() throws Exception {
        var composeFile = DockerComposeFileParser.mergeComposeFileWithEnvFiles("""
                services:
                  web:
                    image: web:1
                    build: .
                    command: ls -l
                    depends_on: [db]
                    env_file: ./web.list
                    networks: [front]
                  db:
                    image: db:1
                    env_file:
                      - path: missing.list
                        required: false
                      - path: web.list
                networks:
                  front:
                volumes:
                  data:
                """, "", Map.of("web.list", "URL=jdbc:db://db?a=b&c=d\n\nEMPTY=\n"));

        assertDeployable("""
                services:
                  web:
                    image: web:1
                    build: .
                    command: ls -l
                    depends_on: [db]
                    networks: [front]
                    environment: {URL: "jdbc:db://db?a=b&c=d", EMPTY: ""}
                  db:
                    image: db:1
                    environment: {URL: "jdbc:db://db?a=b&c=d", EMPTY: ""}
                networks:
                  front:
                volumes:
                  data: {driver: local}
                """, composeFile);
    }

    @Test
    @DisplayName("Anchors, aliases and merge keys are resolved, scalars typed like docker compose does")
    public void resolvesAnchorsAndScalars() throws Exception {
        assertDeployable("""
                x-base: {restart: "no", environment: {MODE: 18, ENABLED: "yes", RATIO: 1.5, NOTHING: null}}
                services:
                  a:
                    image: a:1
                    restart: "no"
                    environment: {MODE: "0022", ENABLED: "yes", RATIO: "1.5", NOTHING: ""}
                    configs: [{source: c, mode: 288}]
                    expose: ["22:22"]
                  b:
                    image: b:1
                    restart: always
                    environment: {MODE: "0022", ENABLED: "yes", RATIO: "1.5", NOTHING: "", B: "1"}
                """, DockerComposeFileParser.parseComposeFile("""
                x-base: &base
                  restart: no
                  environment: &env
                    MODE: 0022
                    ENABLED: yes
                    RATIO: 1.5
                    NOTHING:
                services:
                  a:
                    <<: *base
                    image: a:1
                    configs:
                      - source: c
                        mode: 0440
                    expose:
                      - 22:22
                  b:
                    <<: *base
                    image: b:1
                    restart: always
                    environment:
                      <<: *env
                      B: 1
                """));
    }

    @Test
    @DisplayName("Placeholders of secret variables stay in place in every kind of field")
    public void keepsSecretPlaceholders() {
        var placeholder = "__slm_secret__service_client_secret__";
        var composeFile = DockerComposeFileParser.mergeComposeFileWithEnvFiles("""
                services:
                  web:
                    image: web:1
                    command: ["--secret", "${CLIENT_SECRET}"]
                    environment:
                      - CLIENT_SECRET=
                configs:
                  app:
                    content: |
                      secret = "${CLIENT_SECRET}"
                """, "CLIENT_SECRET=" + placeholder, Map.of());
        DockerComposeFileParser.replaceServiceOptionValuesForEnvironmentVariables(
                List.of(new ServiceOptionValue("web|CLIENT_SECRET", placeholder)), composeFile);

        var web = composeFile.getServices().get("web");
        assertThat(web.getAdditional()).containsEntry("command", List.of("--secret", placeholder));
        assertThat(web.getEnvironment()).containsEntry("CLIENT_SECRET", placeholder);
        assertThat(composeFile.getAdditional().get("configs"))
                .isEqualTo(Map.of("app", Map.of("content", "secret = \"" + placeholder + "\"\n")));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "",
            "No file chosen",
            "services:",
            "services: []",
            "services: {web: }}",
            "services: {web: nginx}",
            "services: {web: {image: 'web:1', image: 'web:2'}}",
            "services: {web: {image: 'web:1', ports: 80}}",
            "services: {web: {image: 'web:1', ports: [{published: 80}]}}",
            "services: {web: {image: 'web:1', volumes: [1]}}",
            "services: {web: {image: 'web:1', environment: {A: [1]}}}",
            "services: {web: {image: 'web:1', env_file: missing.list}}",
            "services: {web: {image: !!java.net.URL 'http://localhost'}}",
            "a: &a [*a]\nservices: {web: {image: 'web:1'}}"
    })
    @DisplayName("Invalid files are rejected")
    public void rejectsInvalidFiles(String content) {
        var deploymentDefinition = new DockerComposeDeploymentDefinition();
        deploymentDefinition.setComposeFile(content);

        assertThatThrownBy(() -> DockerComposeFileParser.validate(deploymentDefinition))
                .isInstanceOf(InvalidDockerComposeFileException.class);
    }

    @Test
    @DisplayName("Aliases cannot expand a small file without limit")
    public void limitsAliasExpansion() {
        var content = new StringBuilder("x0: &x0 [a, a, a, a]\n");
        for (int i = 1; i < 20; i++) {
            content.append("x").append(i).append(": &x").append(i).append(" [*x").append(i - 1).append(", *x").append(i - 1).append("]\n");
        }
        content.append("services: {web: {image: 'web:1'}}\n");

        assertThatThrownBy(() -> DockerComposeFileParser.parseComposeFile(content.toString()))
                .isInstanceOf(InvalidDockerComposeFileException.class);
    }

    @Test
    @DisplayName("Errors name the place, never a value")
    public void errorsContainNoValues() {
        assertThatThrownBy(() -> DockerComposeFileParser.mergeComposeFileWithEnvFiles(
                "services:\n  web:\n    image: web:1\n    environment:\n      PW: \"${PW}\" x\n", "PW=s3cret", Map.of()))
                .hasMessageContaining("line 5").hasMessageNotContaining("s3cret").hasNoCause();
        assertThatThrownBy(() -> DockerComposeFileParser.mergeComposeFileWithEnvFiles(
                "services:\n  web:\n    image: web:1\n    ports: ${PW}\n", "PW=s3cret", Map.of()))
                .hasMessageContaining("services.web.ports").hasMessageNotContaining("s3cret").hasNoCause();
    }
}
