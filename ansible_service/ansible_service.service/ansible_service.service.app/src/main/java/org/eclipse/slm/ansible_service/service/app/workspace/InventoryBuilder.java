package org.eclipse.slm.ansible_service.service.app.workspace;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.fasterxml.jackson.dataformat.yaml.YAMLGenerator;
import org.eclipse.slm.ansible_service.service.app.context.ResolvedHost;

import java.util.*;

/**
 * Writes inventory/hosts.yml, inventory/host_vars/*.yml and ssh/*.key. Connection variables mirror
 * the former inventory helper role.
 */
public class InventoryBuilder {

    static final String SSH_COMMON_ARGS = "-o StrictHostKeyChecking=no -o ServerAliveInterval=10";

    private static final ObjectMapper YAML = new ObjectMapper(new YAMLFactory()
            .disable(YAMLGenerator.Feature.WRITE_DOC_START_MARKER)
            .enable(YAMLGenerator.Feature.MINIMIZE_QUOTES));

    public void write(List<ResolvedHost> hosts, WorkspaceBundle bundle) {
        var localhost = new LinkedHashMap<String, Object>();
        localhost.put("ansible_connection", "local");
        localhost.put("ansible_python_interpreter", "{{ ansible_playbook_python }}");

        var children = new TreeMap<String, Object>();
        for (var host : hosts) {
            for (var group : host.groups()) {
                @SuppressWarnings("unchecked")
                var groupHosts = (Map<String, Object>) ((Map<String, Object>) children
                        .computeIfAbsent(group, g -> new LinkedHashMap<>(Map.of("hosts", new LinkedHashMap<>()))))
                        .get("hosts");
                groupHosts.put(host.name(), new LinkedHashMap<>());
            }
            bundle.file("inventory/host_vars/" + host.name() + ".yml", toYaml(hostVars(host, bundle)), 0600);
        }

        var all = new LinkedHashMap<String, Object>();
        all.put("hosts", new LinkedHashMap<>(Map.of("localhost", localhost)));
        if (!children.isEmpty()) {
            all.put("children", children);
        }
        bundle.file("inventory/hosts.yml", toYaml(Map.of("all", all)), 0644);
    }

    private Map<String, Object> hostVars(ResolvedHost host, WorkspaceBundle bundle) {
        var vars = new LinkedHashMap<String, Object>();
        vars.put("resource_id", host.resourceId() == null ? null : host.resourceId().toString());
        vars.put("ansible_host", host.name());

        if (host.local()) {
            vars.put("ansible_connection", "local");
            if (host.port() != null) {
                vars.put("ansible_port", host.port());
            }
            return vars;
        }

        switch (host.connectionType()) {
            case "winrm" -> {
                vars.put("ansible_connection", "psrp");
                vars.put("ansible_port", host.port());
                vars.put("ansible_user", host.username());
                vars.put("ansible_password", host.password());
                vars.put("ansible_become_method", "runas");
                vars.put("ansible_become_user", host.username());
                vars.put("ansible_become_pass", host.password());
                vars.put("ansible_psrp_port", host.port());
                vars.put("ansible_psrp_connection_timeout", 30);
                vars.put("ansible_psrp_operation_timeout", 120);
                vars.put("ansible_psrp_read_timeout", 360);
                vars.put("ansible_psrp_reconnection_retries", 10);
                vars.put("ansible_psrp_cert_validation", "ignore");
            }
            case "winssh" -> {
                vars.put("ansible_connection", "ssh");
                vars.put("ansible_port", host.port());
                vars.put("ansible_user", host.username());
                vars.put("ansible_shell_type", "cmd");
                vars.put("ansible_become_method", "runas");
                vars.put("ansible_become_user", host.username());
                putSshAuth(host, vars, bundle);
                vars.put("ansible_ssh_common_args", SSH_COMMON_ARGS);
                vars.put("ansible_ssh_retries", 10);
            }
            default -> {
                vars.put("ansible_connection", "ssh");
                vars.put("ansible_port", host.port());
                vars.put("ansible_user", host.username());
                vars.put("ansible_shell_type", "sh");
                vars.put("ansible_python_interpreter", "/usr/bin/python3");
                vars.put("ansible_become_method", "sudo");
                putSshAuth(host, vars, bundle);
                vars.put("ansible_ssh_common_args", SSH_COMMON_ARGS);
                vars.put("ansible_ssh_retries", 10);
            }
        }
        return vars;
    }

    private void putSshAuth(ResolvedHost host, Map<String, Object> vars, WorkspaceBundle bundle) {
        if (host.privateKey() != null) {
            var keyPath = "ssh/" + host.name() + ".key";
            var key = host.privateKey().endsWith("\n") ? host.privateKey() : host.privateKey() + "\n";
            bundle.file(keyPath, key, 0600);
            vars.put("ansible_ssh_private_key_file", "/runner/" + keyPath);
        }
        if (host.password() != null) {
            vars.put("ansible_password", host.password());
            vars.put("ansible_become_pass", host.password());
        }
    }

    private static String toYaml(Object value) {
        try {
            return YAML.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException("Cannot write inventory YAML", e);
        }
    }
}
