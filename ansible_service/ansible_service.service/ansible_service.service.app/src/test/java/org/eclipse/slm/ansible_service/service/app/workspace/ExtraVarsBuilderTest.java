package org.eclipse.slm.ansible_service.service.app.workspace;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.eclipse.slm.ansible_service.service.app.config.AnsibleServiceProperties;
import org.eclipse.slm.ansible_service.service.app.context.ResolvedJobContext;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExtraVarsBuilderTest {

    private final UUID jobId = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private final UUID resourceId = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private final UUID csId = UUID.fromString("44444444-4444-4444-4444-444444444444");

    /** Parses like Ansible: YAML in which the {@code !unsafe} tag marks strings that are never templated. */
    private static Map<String, Object> parse(String text) {
        return unwrap(parseRaw(text));
    }

    private static Object parseRaw(String text) {
        var options = new org.yaml.snakeyaml.LoaderOptions();
        var constructor = new org.yaml.snakeyaml.constructor.SafeConstructor(options) {
            {
                this.yamlConstructors.put(new org.yaml.snakeyaml.nodes.Tag("!unsafe"),
                        new org.yaml.snakeyaml.constructor.AbstractConstruct() {
                            @Override
                            public Object construct(org.yaml.snakeyaml.nodes.Node node) {
                                return new Unsafe(constructScalar((org.yaml.snakeyaml.nodes.ScalarNode) node));
                            }
                        });
            }
        };
        return new org.yaml.snakeyaml.Yaml(constructor).load(text);
    }

    private record Unsafe(String value) {
    }

    @SuppressWarnings("unchecked")
    private static <T> T unwrap(Object o) {
        if (o instanceof Unsafe u) return (T) u.value();
        if (o instanceof Map<?, ?> m) {
            var r = new java.util.LinkedHashMap<Object, Object>();
            m.forEach((k, v) -> r.put(k, unwrap(v)));
            return (T) r;
        }
        if (o instanceof List<?> l) return (T) l.stream().map(e -> unwrap(e)).toList();
        return (T) o;
    }

    private ResolvedJobContext context(Map<String, Object> vars) {
        return new ResolvedJobContext(List.of(resourceId), "docker-1", csId, Map.of("version", "27"), List.of(),
                Map.of("api_key", "k-123"), Map.of("registry", Map.of("username", "u", "password", "p-456")),
                Map.of("admin_password", "pw-789"), vars, null, null);
    }

    @Test
    @SuppressWarnings("unchecked")
    void writesSlmAndSecretsNamespaces() throws Exception {
        var bundle = new WorkspaceBundle();
        new ExtraVarsBuilder().write(jobId, context(Map.of("docker_compose_file", "services: {}")), bundle);

        var extravars = parse(bundle.text("env/extravars"));
        var slm = (Map<String, Object>) extravars.get("slm");
        assertThat(slm).containsEntry("job_id", jobId.toString())
                .containsEntry("resource_ids", List.of(resourceId.toString()))
                .doesNotContainKey("resource_id")
                .containsEntry("service_name", "docker-1")
                .containsEntry("capability_service_id", csId.toString())
                .containsEntry("service_meta", Map.of("version", "27"));

        var secrets = (Map<String, Object>) extravars.get("slm_secrets");
        assertThat(secrets).containsEntry("capability", Map.of("api_key", "k-123"))
                .containsEntry("params", Map.of("admin_password", "pw-789"))
                .containsEntry("refs", Map.of("registry", Map.of("username", "u", "password", "p-456")));

        assertThat(extravars).containsEntry("docker_compose_file", "services: {}");
        assertThat(bundle.entries().get("env/extravars").mode()).isEqualTo(0600);
    }

    @Test
    @SuppressWarnings("unchecked")
    void writesAllResourceIdsInRequestOrderAndAnEmptyListWithoutResources() throws Exception {
        var other = UUID.fromString("22222222-2222-2222-2222-222222222222");
        var several = new ResolvedJobContext(List.of(other, resourceId), null, null, Map.of(), List.of(), Map.of(),
                Map.of(), Map.of(), Map.of(), null, null);
        var none = new ResolvedJobContext(null, null, null, Map.of(), List.of(), Map.of(), Map.of(), Map.of(),
                Map.of(), null, null);

        var bundle = new WorkspaceBundle();
        new ExtraVarsBuilder().write(jobId, several, bundle);
        assertThat((Map<String, Object>) parse(bundle.text("env/extravars")).get("slm"))
                .containsEntry("resource_ids", List.of(other.toString(), resourceId.toString()));

        var bundle2 = new WorkspaceBundle();
        new ExtraVarsBuilder().write(jobId, none, bundle2);
        assertThat((Map<String, Object>) parse(bundle2.text("env/extravars")).get("slm"))
                .containsEntry("resource_ids", List.of());
    }

    @Test
    void rejectsReservedVariableNames() {
        assertThatThrownBy(() -> new ExtraVarsBuilder().write(jobId, context(Map.of("slm", "x")), new WorkspaceBundle()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("slm");
        assertThatThrownBy(() -> new ExtraVarsBuilder().write(jobId, context(Map.of("slm_secrets", "x")), new WorkspaceBundle()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("slm_secrets");
    }

    @Test
    @SuppressWarnings("unchecked")
    void nullIdsAreOmitted() throws Exception {
        var ctx = new ResolvedJobContext(List.of(resourceId), null, null, Map.of(), List.of(), Map.of(), Map.of(), Map.of(),
                Map.of(), null, null);
        var bundle = new WorkspaceBundle();
        new ExtraVarsBuilder().write(jobId, ctx, bundle);

        var slm = (Map<String, Object>) parse(bundle.text("env/extravars")).get("slm");
        assertThat(slm).doesNotContainKeys("service_name", "capability_service_id");
    }

    @Test
    void rejectsAnsiblePrefixedAndMagicVariableNames() {
        for (var name : List.of("ansible_host", "ansible_become_pass", "ansible_ssh_common_args", "hostvars", "groups",
                "group_names", "inventory_hostname", "inventory_hostname_short", "inventory_dir", "inventory_file",
                "playbook_dir", "role_path", "omit", "environment", "vars", "inventory_custom", "playbook_x",
                "play_hosts", "role_name", "role_names")) {
            assertThatThrownBy(() -> new ExtraVarsBuilder().write(jobId, context(Map.of(name, "x")), new WorkspaceBundle()))
                    .as(name).isInstanceOf(IllegalArgumentException.class).hasMessageContaining(name);
        }
    }

    @Test
    void sharedValidatorRejectsReservedNamesAndAcceptsOrdinaryOnes() {
        for (var name : List.of("slm", "slm_secrets", "ansible_host", "inventory_x", "playbook_dir", "hostvars", "omit")) {
            assertThatThrownBy(() -> ExtraVarsBuilder.validateVariableNames(List.of("ok", name)))
                    .as(name).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("'" + name + "'");
        }
        ExtraVarsBuilder.validateVariableNames(List.of("my_ansible_x", "groups_extra", "app_version"));
    }

    @Test
    void allowsOrdinaryNamesThatOnlyResembleReservedOnes() {
        new ExtraVarsBuilder().write(jobId, context(Map.of("my_ansible_x", 1, "groups_extra", 2, "hostvars_x", 3)),
                new WorkspaceBundle());
    }

    @Test
    @SuppressWarnings("unchecked")
    void keepsJsonTypes() throws Exception {
        var vars = new java.util.LinkedHashMap<String, Object>();
        vars.put("count", 3);
        vars.put("ratio", 1.5);
        vars.put("enabled", true);
        vars.put("ports", List.of(80, 443));
        vars.put("nested", Map.of("a", Map.of("b", List.of("x", false))));
        vars.put("nothing", null);
        var bundle = new WorkspaceBundle();
        new ExtraVarsBuilder().write(jobId, context(vars), bundle);

        var extravars = parse(bundle.text("env/extravars"));
        assertThat(extravars.get("count")).isEqualTo(3);
        assertThat(extravars.get("ratio")).isEqualTo(1.5);
        assertThat(extravars.get("enabled")).isEqualTo(true);
        assertThat(extravars.get("ports")).isEqualTo(List.of(80, 443));
        assertThat(extravars.get("nested")).isEqualTo(Map.of("a", Map.of("b", List.of("x", false))));
        assertThat(extravars).containsEntry("nothing", null);
    }

    /** Every string value (not key) must be tagged !unsafe, so Ansible never templates it. */
    private static void assertAllStringsUnsafe(Object o, String path) {
        if (o instanceof Map<?, ?> m) {
            m.forEach((k, v) -> assertAllStringsUnsafe(v, path + "." + k));
        } else if (o instanceof List<?> l) {
            for (var e : l) assertAllStringsUnsafe(e, path + "[]");
        } else if (o instanceof String) {
            org.junit.jupiter.api.Assertions.fail("string value not tagged !unsafe at " + path);
        }
    }

    @Test
    void everyStringValueIsTaggedUnsafeSoJinjaInVariablesIsNeverEvaluated() {
        var evil = "{{ lookup('pipe', 'id') }}";
        var vars = new java.util.LinkedHashMap<String, Object>();
        vars.put("plain", evil);
        vars.put("quote\"s", "a \"quoted\" \\ value\nline2 {% if x %}");
        vars.put("nested", Map.of("list", List.of(evil, 1, true)));
        var ctx = new ResolvedJobContext(List.of(resourceId), evil, csId, Map.of("meta", evil), List.of(),
                Map.of("cap", evil), Map.of("ref", Map.of("password", evil)), Map.of("secret", evil), vars, null, null);
        var bundle = new WorkspaceBundle();
        new ExtraVarsBuilder(new AnsibleServiceProperties.Platform("h", "https://kc", null, " ")).write(jobId, ctx, bundle);

        var raw = parseRaw(bundle.text("env/extravars"));
        assertAllStringsUnsafe(raw, "$");
        var parsed = parse(bundle.text("env/extravars"));
        assertThat(parsed).containsEntry("plain", evil).containsEntry("quote\"s", "a \"quoted\" \\ value\nline2 {% if x %}");
        assertThat(parsed.get("nested")).isEqualTo(Map.of("list", List.of(evil, 1, true)));
    }

    @Test
    @SuppressWarnings("unchecked")
    void platformBlockContainsOnlyTheConfiguredPublicFields() {
        var bundle = new WorkspaceBundle();
        new ExtraVarsBuilder(new AnsibleServiceProperties.Platform("slm.example", "https://slm.example/auth", null, " "))
                .write(jobId, context(Map.of()), bundle);

        var slm = (Map<String, Object>) parse(bundle.text("env/extravars")).get("slm");
        assertThat((Map<String, Object>) slm.get("platform")).containsExactly(
                Map.entry("hostname", "slm.example"), Map.entry("keycloakUrl", "https://slm.example/auth"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void platformBlockIsOmittedWhenNothingIsConfigured() {
        for (var builder : List.of(new ExtraVarsBuilder(), new ExtraVarsBuilder(new AnsibleServiceProperties.Platform(null, "", null, null)))) {
            var bundle = new WorkspaceBundle();
            builder.write(jobId, context(Map.of()), bundle);
            assertThat((Map<String, Object>) parse(bundle.text("env/extravars")).get("slm")).doesNotContainKey("platform");
        }
    }
}
