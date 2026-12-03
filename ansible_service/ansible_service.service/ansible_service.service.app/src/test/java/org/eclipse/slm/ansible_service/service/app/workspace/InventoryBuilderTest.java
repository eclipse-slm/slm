package org.eclipse.slm.ansible_service.service.app.workspace;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import org.eclipse.slm.ansible_service.service.app.context.ResolvedHost;
import org.junit.jupiter.api.Test;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.AbstractConstruct;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.ScalarNode;
import org.yaml.snakeyaml.nodes.Tag;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class InventoryBuilderTest {

    private static final ObjectMapper YAML = new ObjectMapper(new YAMLFactory());

    private final ResolvedHost sshHost = new ResolvedHost("10.0.0.5",
            UUID.fromString("11111111-1111-1111-1111-111111111111"), List.of("docker", "ssh"), "ssh", 2222,
            "ubuntu", null, "-----BEGIN KEY-----\nabc\n-----END KEY-----\n", false);

    private final ResolvedHost winrmHost = new ResolvedHost("10.0.0.6",
            UUID.fromString("22222222-2222-2222-2222-222222222222"), List.of("winrm"), "winrm", 5985,
            "admin", "winpw", null, false);

    private Object golden(String path) throws Exception {
        try (var in = getClass().getResourceAsStream("/golden/" + path)) {
            return YAML.readValue(new String(in.readAllBytes(), StandardCharsets.UTF_8), Object.class);
        }
    }

    private Object parsed(WorkspaceBundle bundle, String path) throws Exception {
        return YAML.readValue(bundle.text(path), Object.class);
    }

    @Test
    void buildsInventoryMatchingGoldenFiles() throws Exception {
        var bundle = new WorkspaceBundle();
        new InventoryBuilder().write(List.of(sshHost, winrmHost), bundle);

        assertThat(parsed(bundle, "inventory/hosts.yml")).isEqualTo(golden("inventory/hosts.yml"));
        assertThat(parsed(bundle, "inventory/host_vars/10.0.0.5.yml")).isEqualTo(golden("inventory/host_vars/10.0.0.5.yml"));
        assertThat(parsed(bundle, "inventory/host_vars/10.0.0.6.yml")).isEqualTo(golden("inventory/host_vars/10.0.0.6.yml"));
    }

    @Test
    void writesPrivateKeyWithStrictMode() {
        var bundle = new WorkspaceBundle();
        new InventoryBuilder().write(List.of(sshHost), bundle);

        var key = bundle.entries().get("ssh/10.0.0.5.key");
        assertThat(key.mode()).isEqualTo(0600);
        assertThat(new String(key.content(), StandardCharsets.UTF_8)).endsWith("-----END KEY-----\n");
        assertThat(bundle.entries().get("inventory/host_vars/10.0.0.5.yml").mode()).isEqualTo(0600);
    }

    @Test
    void sshWithPasswordSetsPasswordAndBecomePass() throws Exception {
        var host = new ResolvedHost("10.0.0.7", UUID.randomUUID(), List.of("ssh"), "ssh", 22, "pi", "pipw", null, false);
        var bundle = new WorkspaceBundle();
        new InventoryBuilder().write(List.of(host), bundle);

        @SuppressWarnings("unchecked")
        var vars = (Map<String, Object>) parsed(bundle, "inventory/host_vars/10.0.0.7.yml");
        assertThat(vars).containsEntry("ansible_password", "pipw").containsEntry("ansible_become_pass", "pipw")
                .doesNotContainKey("ansible_ssh_private_key_file");
    }

    @Test
    void winsshUsesCmdShellAndRunas() throws Exception {
        var host = new ResolvedHost("10.0.0.8", UUID.randomUUID(), List.of("winssh"), "winssh", 22, "admin", "pw12", null, false);
        var bundle = new WorkspaceBundle();
        new InventoryBuilder().write(List.of(host), bundle);

        @SuppressWarnings("unchecked")
        var vars = (Map<String, Object>) parsed(bundle, "inventory/host_vars/10.0.0.8.yml");
        assertThat(vars).containsEntry("ansible_connection", "ssh").containsEntry("ansible_shell_type", "cmd")
                .containsEntry("ansible_become_method", "runas");
    }

    @Test
    void localHostUsesLocalConnectionAndPlaybookPython() throws Exception {
        var host = new ResolvedHost("10.0.0.9", UUID.randomUUID(), List.of("http"), "http", 8080, null, null, null, true);
        var bundle = new WorkspaceBundle();
        new InventoryBuilder().write(List.of(host), bundle);

        @SuppressWarnings("unchecked")
        var vars = (Map<String, Object>) parsed(bundle, "inventory/host_vars/10.0.0.9.yml");
        assertThat(vars).containsEntry("ansible_connection", "local")
                .containsEntry("ansible_python_interpreter", "{{ ansible_playbook_python }}")
                .doesNotContainKey("ansible_port");
    }

    @Test
    void emptyHostListYieldsLocalhostOnly() throws Exception {
        var bundle = new WorkspaceBundle();
        new InventoryBuilder().write(List.of(), bundle);

        @SuppressWarnings("unchecked")
        var all = (Map<String, Object>) ((Map<String, Object>) parsed(bundle, "inventory/hosts.yml")).get("all");
        assertThat(((Map<String, Object>) all.get("hosts")).keySet()).containsExactly("localhost");
    }

    /** YAML 1.1 loader (as used by Ansible/PyYAML) that maps !unsafe scalars to plain strings. */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> loadYaml11(String yaml) {
        var constructor = new SafeConstructor(new LoaderOptions()) {
            {
                this.yamlConstructors.put(new Tag("!unsafe"), new AbstractConstruct() {
                    @Override
                    public Object construct(Node node) {
                        return constructScalar((ScalarNode) node);
                    }
                });
            }
        };
        return (Map<String, Object>) new Yaml(constructor).load(yaml);
    }

    @ParameterizedTest
    @ValueSource(strings = {"12345678", "0x1F", "1_000", "12:30:00", "yes", "no", "on", "off", "y", "true",
            "null", "~", "1e5", ".5", "0o17", "017", "2001-12-14", "+12", "-1.5"})
    void yaml11AmbiguousStringsStayStrings(String value) {
        var host = new ResolvedHost("10.0.0.10", UUID.randomUUID(), List.of("ssh"), "ssh", 22, value, value, null, false);
        var bundle = new WorkspaceBundle();
        new InventoryBuilder().write(List.of(host), bundle);

        var vars = loadYaml11(bundle.text("inventory/host_vars/10.0.0.10.yml"));
        assertThat(vars.get("ansible_user")).isEqualTo(value);
        assertThat(vars.get("ansible_password")).isEqualTo(value);
        assertThat(vars.get("ansible_become_pass")).isEqualTo(value);
    }

    @Test
    void plainStringValuesThatYaml11ReadsAsNonStringAreQuoted() {
        var host = new ResolvedHost("10.0.0.10", UUID.randomUUID(), List.of("on", "12345"), "ssh", 22, "u", "p4ssw0rd", null, false);
        var bundle = new WorkspaceBundle();
        new InventoryBuilder().write(List.of(host), bundle);

        @SuppressWarnings("unchecked")
        var children = (Map<String, Object>) ((Map<String, Object>) loadYaml11(bundle.text("inventory/hosts.yml")).get("all")).get("children");
        assertThat(children).containsKeys("on", "12345");
    }

    @Test
    void numericLookingCredentialsMatchGolden() throws Exception {
        var host = new ResolvedHost("10.0.0.11", UUID.fromString("33333333-3333-3333-3333-333333333333"),
                List.of("winrm"), "winrm", 5986, "0x1F", "12345678", null, false);
        var bundle = new WorkspaceBundle();
        new InventoryBuilder().write(List.of(host), bundle);

        var text = bundle.text("inventory/host_vars/10.0.0.11.yml");
        assertThat(loadYaml11(text)).isEqualTo(loadYaml11(goldenText("inventory/host_vars/10.0.0.11.yml")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{{ lookup('pipe','id') }}", "pa{%ss", "{{x}}12345", "{# c #}pw"})
    void credentialsAreWrittenUnsafe(String secret) {
        var winrm = new ResolvedHost("10.0.0.12", UUID.randomUUID(), List.of("winrm"), "winrm", 5985, "adm{{", secret, null, false);
        var ssh = new ResolvedHost("10.0.0.13", UUID.randomUUID(), List.of("ssh"), "ssh", 22, "ub{%", secret, null, false);
        var winssh = new ResolvedHost("10.0.0.14", UUID.randomUUID(), List.of("winssh"), "winssh", 22, "w{{", secret, null, false);
        var bundle = new WorkspaceBundle();
        new InventoryBuilder().write(List.of(winrm, ssh, winssh), bundle);

        for (var host : List.of(winrm, ssh, winssh)) {
            var text = bundle.text("inventory/host_vars/" + host.name() + ".yml");
            assertThat(text).containsPattern("(?m)^ansible_password: !unsafe ")
                    .containsPattern("(?m)^ansible_become_pass: !unsafe ")
                    .containsPattern("(?m)^ansible_user: !unsafe ");
            var vars = loadYaml11(text);
            assertThat(vars).containsEntry("ansible_password", secret).containsEntry("ansible_become_pass", secret)
                    .containsEntry("ansible_user", host.username());
        }
        assertThat(bundle.text("inventory/host_vars/10.0.0.12.yml")).containsPattern("(?m)^ansible_become_user: !unsafe ");
        assertThat(bundle.text("inventory/host_vars/10.0.0.14.yml")).containsPattern("(?m)^ansible_become_user: !unsafe ");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "../etc", "a/b", "a\\b", "..", "host name", "host\tname", "-host", "host-", "a..b",
            "exa_mple.com", "1.2.3.4/24", "fe80::1%eth0", ":::", "1::2::3"})
    void rejectsInvalidHostNames(String name) {
        var host = new ResolvedHost(name, UUID.randomUUID(), List.of("ssh"), "ssh", 22, "u", "pw12", null, false);

        assertThatThrownBy(() -> new InventoryBuilder().write(List.of(host), new WorkspaceBundle()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("host name");
    }

    @Test
    void rejectsNullHostName() {
        var host = new ResolvedHost(null, UUID.randomUUID(), List.of("ssh"), "ssh", 22, "u", "pw12", null, false);

        assertThatThrownBy(() -> new InventoryBuilder().write(List.of(host), new WorkspaceBundle()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("host name");
    }

    @ParameterizedTest
    @ValueSource(strings = {"example.com", "vm-1", "a", "10.0.0.5", "fe80::1", "::1", "2001:db8::8a2e:370:7334",
            "::ffff:192.168.1.1", "1:2:3:4:5:6:7:8", "my.host.example.org"})
    void acceptsValidHostNames(String name) {
        var host = new ResolvedHost(name, UUID.randomUUID(), List.of("ssh"), "ssh", 22, "u", "pw12", null, false);
        var bundle = new WorkspaceBundle();
        new InventoryBuilder().write(List.of(host), bundle);

        assertThat(loadYaml11(bundle.text("inventory/host_vars/" + name + ".yml"))).containsEntry("ansible_host", name);
        @SuppressWarnings("unchecked")
        var ssh = (Map<String, Object>) ((Map<String, Object>) ((Map<String, Object>)
                loadYaml11(bundle.text("inventory/hosts.yml")).get("all")).get("children")).get("ssh");
        assertThat((Map<String, Object>) ssh.get("hosts")).containsOnlyKeys(name);
    }

    @Test
    void duplicateHostNamesGetUniqueInventoryHostnames() throws Exception {
        var a = new ResolvedHost("10.0.0.20", UUID.fromString("aaaaaaaa-0000-0000-0000-000000000001"), List.of("ssh"), "ssh", 2201, "u", null, "KEY-A", false);
        var b = new ResolvedHost("10.0.0.20", UUID.fromString("aaaaaaaa-0000-0000-0000-000000000002"), List.of("ssh"), "ssh", 2202, "u", null, "KEY-B", false);
        var c = new ResolvedHost("10.0.0.21", UUID.randomUUID(), List.of("ssh"), "ssh", 22, "u", "pw12", null, false);
        var bundle = new WorkspaceBundle();
        new InventoryBuilder().write(List.of(a, b, c), bundle);

        assertThat(bundle.entries()).containsKeys("inventory/host_vars/10.0.0.20_2201.yml", "inventory/host_vars/10.0.0.20_2202.yml",
                "inventory/host_vars/10.0.0.21.yml", "ssh/10.0.0.20_2201.key", "ssh/10.0.0.20_2202.key")
                .doesNotContainKey("inventory/host_vars/10.0.0.20.yml");
        assertThat(bundle.text("ssh/10.0.0.20_2201.key")).isEqualTo("KEY-A\n");
        assertThat(bundle.text("ssh/10.0.0.20_2202.key")).isEqualTo("KEY-B\n");
        @SuppressWarnings("unchecked")
        var varsA = (Map<String, Object>) parsed(bundle, "inventory/host_vars/10.0.0.20_2201.yml");
        assertThat(varsA).containsEntry("ansible_host", "10.0.0.20").containsEntry("ansible_port", 2201)
                .containsEntry("ansible_ssh_private_key_file", "/runner/ssh/10.0.0.20_2201.key");
        @SuppressWarnings("unchecked")
        var ssh = (Map<String, Object>) ((Map<String, Object>) ((Map<String, Object>) ((Map<String, Object>)
                parsed(bundle, "inventory/hosts.yml")).get("all")).get("children")).get("ssh");
        assertThat(((Map<String, Object>) ssh.get("hosts")).keySet())
                .containsExactlyInAnyOrder("10.0.0.20_2201", "10.0.0.20_2202", "10.0.0.21");
    }

    @Test
    void duplicateHostNamesWithSamePortFallBackToResourceId() {
        var idA = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000001");
        var idB = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000002");
        var a = new ResolvedHost("vm.example", idA, List.of("ssh"), "ssh", 22, "u", "pw12", null, false);
        var b = new ResolvedHost("vm.example", idB, List.of("ssh"), "ssh", 22, "u", "pw34", null, false);
        var bundle = new WorkspaceBundle();
        new InventoryBuilder().write(List.of(a, b), bundle);

        assertThat(bundle.entries()).containsKeys("inventory/host_vars/vm.example_" + idA + ".yml",
                "inventory/host_vars/vm.example_" + idB + ".yml");
    }

    @Test
    void duplicateHostsWithoutDistinguishingDataAreRejected() {
        var id = UUID.randomUUID();
        var a = new ResolvedHost("vm.example", id, List.of("ssh"), "ssh", 22, "u", "pw12", null, false);
        var b = new ResolvedHost("vm.example", id, List.of("ssh"), "ssh", 22, "u", "pw12", null, false);

        assertThatThrownBy(() -> new InventoryBuilder().write(List.of(a, b), new WorkspaceBundle()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("vm.example");
    }

    @Test
    void missingConnectionTypeForRemoteHostIsRejected() {
        var host = new ResolvedHost("10.0.0.30", UUID.randomUUID(), List.of("x"), null, 22, "u", "pw12", null, false);

        assertThatThrownBy(() -> new InventoryBuilder().write(List.of(host), new WorkspaceBundle()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("connectionType missing for host 10.0.0.30");
    }

    @Test
    void missingConnectionTypeForLocalHostIsAccepted() {
        var host = new ResolvedHost("10.0.0.31", UUID.randomUUID(), List.of(), null, null, null, null, null, true);
        var bundle = new WorkspaceBundle();
        new InventoryBuilder().write(List.of(host), bundle);

        assertThat(bundle.text("inventory/host_vars/10.0.0.31.yml")).contains("ansible_connection: local");
    }

    @Test
    void privateKeyCrlfIsNormalised() {
        var host = new ResolvedHost("10.0.0.32", UUID.randomUUID(), List.of("ssh"), "ssh", 22, "u", null,
                "-----BEGIN KEY-----\r\nabc\r\n-----END KEY-----", false);
        var bundle = new WorkspaceBundle();
        new InventoryBuilder().write(List.of(host), bundle);

        assertThat(bundle.text("ssh/10.0.0.32.key")).isEqualTo("-----BEGIN KEY-----\nabc\n-----END KEY-----\n");
    }

    @Test
    void reservedGroupsAreSkippedAndInvalidCharactersReplaced() throws Exception {
        var host = new ResolvedHost("10.0.0.33", UUID.randomUUID(),
                List.of("all", "ungrouped", "localhost", "my-group", "web.servers", "ssh", "a b"), "ssh", 22, "u", "pw12", null, false);
        var bundle = new WorkspaceBundle();
        new InventoryBuilder().write(List.of(host), bundle);

        @SuppressWarnings("unchecked")
        var children = (Map<String, Object>) ((Map<String, Object>) ((Map<String, Object>)
                parsed(bundle, "inventory/hosts.yml")).get("all")).get("children");
        assertThat(children.keySet()).containsExactlyInAnyOrder("my_group", "web_servers", "ssh", "a_b");
    }

    @Test
    void nullGroupsAreTolerated() {
        var host = new ResolvedHost("10.0.0.34", UUID.randomUUID(), null, "ssh", 22, "u", "pw12", null, false);
        var bundle = new WorkspaceBundle();
        new InventoryBuilder().write(List.of(host), bundle);

        assertThat(bundle.text("inventory/hosts.yml")).doesNotContain("children");
    }

    private String goldenText(String path) throws Exception {
        try (var in = getClass().getResourceAsStream("/golden/" + path)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static List<ResolvedHost> members(int n) {
        var hosts = new java.util.ArrayList<ResolvedHost>();
        for (var i = 0; i < n; i++) {
            hosts.add(new ResolvedHost("10.1.0." + (i + 1), new UUID(0, i + 1), List.of("ssh", "k3s"), "ssh", 22,
                    "ubuntu", "pw" + i, null, false));
        }
        return hosts;
    }

    @Test
    void manyHostsGetOwnHostVarsUnsafeSecretsAndGroups() throws Exception {
        var hosts = members(5);
        var bundle = new WorkspaceBundle();
        new InventoryBuilder().write(hosts, bundle);

        @SuppressWarnings("unchecked")
        var all = (Map<String, Object>) ((Map<String, Object>) parsed(bundle, "inventory/hosts.yml")).get("all");
        @SuppressWarnings("unchecked")
        var children = (Map<String, Map<String, Map<String, Object>>>) all.get("children");
        assertThat(children.keySet()).containsExactlyInAnyOrder("ssh", "k3s");
        assertThat(children.get("ssh").get("hosts")).hasSize(5);
        for (var i = 1; i <= 5; i++) {
            var yaml = bundle.text("inventory/host_vars/10.1.0." + i + ".yml");
            assertThat(yaml).contains("ansible_password: !unsafe \"pw" + (i - 1) + "\"");
            assertThat(loadYaml11(yaml)).containsEntry("ansible_host", "10.1.0." + i)
                    .containsEntry("resource_id", new UUID(0, i).toString());
        }
    }

    @Test
    void callerGroupsOfEachResourceBecomeInventoryGroups() throws Exception {
        var server = new ResolvedHost("10.1.0.1", new UUID(0, 1), List.of("ssh", "k3s_server"), "ssh", 22, "u", null,
                null, false);
        var agent = new ResolvedHost("10.1.0.2", new UUID(0, 2), List.of("ssh", "k3s_agent", "scale_target", "bad-name"),
                "ssh", 22, "u", null, null, false);
        var bundle = new WorkspaceBundle();
        new InventoryBuilder().write(List.of(server, agent), bundle);

        @SuppressWarnings("unchecked")
        var all = (Map<String, Object>) ((Map<String, Object>) parsed(bundle, "inventory/hosts.yml")).get("all");
        @SuppressWarnings("unchecked")
        var children = (Map<String, Map<String, Map<String, Object>>>) all.get("children");
        assertThat(children.get("k3s_server").get("hosts").keySet()).containsExactly("10.1.0.1");
        assertThat(children.get("k3s_agent").get("hosts").keySet()).containsExactly("10.1.0.2");
        assertThat(children.get("scale_target").get("hosts").keySet()).containsExactly("10.1.0.2");
        assertThat(children.get("bad_name").get("hosts").keySet()).containsExactly("10.1.0.2");
        assertThat(children.get("ssh").get("hosts").keySet()).containsExactly("10.1.0.1", "10.1.0.2");
        assertThat(children.keySet()).containsExactlyInAnyOrder("ssh", "k3s_server", "k3s_agent", "scale_target", "bad_name");
    }

    @Test
    void invalidHostNameAmongManyHostsIsRejected() {
        var hosts = new java.util.ArrayList<>(members(3));
        hosts.add(new ResolvedHost("bad host;rm", new UUID(0, 9), List.of("ssh"), "ssh", 22, "u", null, null, false));

        assertThatThrownBy(() -> new InventoryBuilder().write(hosts, new WorkspaceBundle()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Invalid host name");
    }

    @Test
    void duplicateHostNamesOfDifferentResourcesGetUniqueInventoryNames() {
        var a = new ResolvedHost("10.9.9.9", new UUID(0, 1), List.of("ssh"), "ssh", 2201, "u", null, null, false);
        var b = new ResolvedHost("10.9.9.9", new UUID(0, 2), List.of("ssh"), "ssh", 2202, "u", null, null, false);
        var bundle = new WorkspaceBundle();
        new InventoryBuilder().write(List.of(a, b), bundle);

        assertThat(bundle.entries()).containsKeys("inventory/host_vars/10.9.9.9_2201.yml", "inventory/host_vars/10.9.9.9_2202.yml");
    }
}
