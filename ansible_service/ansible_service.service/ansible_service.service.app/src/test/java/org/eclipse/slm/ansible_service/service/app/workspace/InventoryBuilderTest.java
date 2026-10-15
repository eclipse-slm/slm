package org.eclipse.slm.ansible_service.service.app.workspace;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import org.eclipse.slm.ansible_service.service.app.context.ResolvedHost;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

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
    void localHostUsesLocalConnection() throws Exception {
        var host = new ResolvedHost("10.0.0.9", UUID.randomUUID(), List.of("http"), "http", 8080, null, null, null, true);
        var bundle = new WorkspaceBundle();
        new InventoryBuilder().write(List.of(host), bundle);

        @SuppressWarnings("unchecked")
        var vars = (Map<String, Object>) parsed(bundle, "inventory/host_vars/10.0.0.9.yml");
        assertThat(vars).containsEntry("ansible_connection", "local").containsEntry("ansible_port", 8080);
    }

    @Test
    void emptyHostListYieldsLocalhostOnly() throws Exception {
        var bundle = new WorkspaceBundle();
        new InventoryBuilder().write(List.of(), bundle);

        @SuppressWarnings("unchecked")
        var all = (Map<String, Object>) ((Map<String, Object>) parsed(bundle, "inventory/hosts.yml")).get("all");
        assertThat(((Map<String, Object>) all.get("hosts")).keySet()).containsExactly("localhost");
    }
}
