package org.eclipse.slm.ansible_service.service.app.workspace;

import org.eclipse.slm.ansible_service.service.app.context.ResolvedHost;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.nodes.Tag;
import org.yaml.snakeyaml.representer.Representer;

import java.util.*;
import java.util.regex.Pattern;

/**
 * Writes inventory/hosts.yml, inventory/host_vars/*.yml and ssh/*.key. Connection variables mirror
 * the former inventory helper role.
 * <ul>
 *     <li>Host names must be RFC 1123 host names, IPv4 or IPv6 addresses (no brackets, no zone id).</li>
 *     <li>If several hosts share a name, all of them get the inventory hostname {@code <name>_<port>} (or
 *     {@code <name>_<resourceId>} if that is still ambiguous); {@code ansible_host} stays the address.
 *     Host vars and key files are named after the inventory hostname.</li>
 *     <li>Credentials ({@code ansible_user}, {@code ansible_password}, {@code ansible_become_user},
 *     {@code ansible_become_pass}) are written as {@code !unsafe} scalars so Ansible never templates them.</li>
 *     <li>YAML is written with SnakeYAML, whose YAML 1.1 representer quotes every string that a YAML 1.1 loader
 *     (PyYAML, used by Ansible) would read as non-string ({@code 0x1F}, {@code 1_000}, {@code 12:30:00},
 *     {@code yes}, {@code on}, {@code ~}, {@code 2001-12-14}, ...).</li>
 * </ul>
 */
public class InventoryBuilder {

    static final String SSH_COMMON_ARGS = "-o StrictHostKeyChecking=no -o ServerAliveInterval=10";

    private static final Set<String> RESERVED_GROUPS = Set.of("all", "ungrouped", "localhost");
    private static final Pattern INVALID_GROUP_CHARS = Pattern.compile("[^A-Za-z0-9_]");
    private static final Pattern HOSTNAME_LABEL = Pattern.compile("[A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?");
    private static final Pattern IPV4 = Pattern.compile(
            "((25[0-5]|2[0-4][0-9]|1[0-9]{2}|[1-9]?[0-9])\\.){3}(25[0-5]|2[0-4][0-9]|1[0-9]{2}|[1-9]?[0-9])");
    private static final Pattern HEX_GROUP = Pattern.compile("[0-9A-Fa-f]{1,4}");

    /** Group of the hosts of the primary resource, written for jobs with additional resources. */
    public static final String GROUP_PRIMARY = "slm_primary";
    /** Group of the hosts of the additional resources, written for jobs with additional resources. */
    public static final String GROUP_ADDITIONAL = "slm_additional";

    public void write(List<ResolvedHost> hosts, WorkspaceBundle bundle) {
        write(hosts, null, false, bundle);
    }

    /**
     * @param primaryResourceId   resource of the job; with {@code multiTarget} hosts of this resource join the group
     *                            {@link #GROUP_PRIMARY}, all other hosts {@link #GROUP_ADDITIONAL}
     * @param multiTarget         whether the job has additional resources
     */
    public void write(List<ResolvedHost> hosts, UUID primaryResourceId, boolean multiTarget, WorkspaceBundle bundle) {
        var inventoryNames = inventoryHostnames(hosts);

        var localhost = new LinkedHashMap<String, Object>();
        localhost.put("ansible_connection", "local");
        localhost.put("ansible_python_interpreter", "{{ ansible_playbook_python }}");

        var children = new TreeMap<String, Object>();
        for (var i = 0; i < hosts.size(); i++) {
            var host = hosts.get(i);
            var inventoryName = inventoryNames.get(i);
            var vars = hostVars(host, inventoryName, bundle);
            var groups = groupNames(host);
            if (multiTarget) {
                groups.add(primaryResourceId != null && primaryResourceId.equals(host.resourceId())
                        ? GROUP_PRIMARY : GROUP_ADDITIONAL);
            }
            for (var group : groups) {
                @SuppressWarnings("unchecked")
                var groupHosts = (Map<String, Object>) ((Map<String, Object>) children
                        .computeIfAbsent(group, g -> new LinkedHashMap<>(Map.of("hosts", new LinkedHashMap<>()))))
                        .get("hosts");
                groupHosts.put(inventoryName, new LinkedHashMap<>());
            }
            bundle.file("inventory/host_vars/" + inventoryName + ".yml", toYaml(vars), 0600);
        }

        var all = new LinkedHashMap<String, Object>();
        all.put("hosts", new LinkedHashMap<>(Map.of("localhost", localhost)));
        if (!children.isEmpty()) {
            all.put("children", children);
        }
        bundle.file("inventory/hosts.yml", toYaml(Map.of("all", all)), 0644);
    }

    /** Validates host names and resolves unique inventory hostnames (same order as {@code hosts}). */
    private static List<String> inventoryHostnames(List<ResolvedHost> hosts) {
        var nameCounts = new HashMap<String, Integer>();
        for (var host : hosts) {
            validateHostName(host.name());
            nameCounts.merge(host.name(), 1, Integer::sum);
        }
        // "localhost" is defined implicitly in hosts.yml, a resource host must not merge into it
        nameCounts.computeIfPresent("localhost", (k, v) -> v + 1);

        var portCandidates = new HashMap<String, Integer>();
        for (var host : hosts) {
            if (nameCounts.get(host.name()) > 1 && host.port() != null) {
                portCandidates.merge(host.name() + "_" + host.port(), 1, Integer::sum);
            }
        }

        var result = new ArrayList<String>();
        var used = new HashSet<String>(List.of("localhost"));
        for (var host : hosts) {
            String name = host.name();
            if (nameCounts.get(name) > 1) {
                var byPort = host.port() == null ? null : name + "_" + host.port();
                if (byPort != null && portCandidates.get(byPort) == 1 && !nameCounts.containsKey(byPort)) {
                    name = byPort;
                } else {
                    name = host.resourceId() == null ? null : host.name() + "_" + host.resourceId();
                }
            }
            if (name == null || !used.add(name)) {
                throw new IllegalArgumentException("Cannot derive a unique inventory hostname for host " + host.name()
                        + " (port " + host.port() + ", resource " + host.resourceId() + ")");
            }
            result.add(name);
        }
        return result;
    }

    static void validateHostName(String name) {
        if (name == null || name.isEmpty()) {
            throw new IllegalArgumentException("Invalid host name: must not be empty");
        }
        if (!isHostname(name) && !isIpv6(name)) {
            throw new IllegalArgumentException("Invalid host name '" + name
                    + "': expected an RFC 1123 host name, IPv4 or IPv6 address");
        }
    }

    private static boolean isHostname(String name) {
        if (name.length() > 253) {
            return false;
        }
        if (IPV4.matcher(name).matches()) {
            return true;
        }
        for (var label : name.split("\\.", -1)) {
            if (!HOSTNAME_LABEL.matcher(label).matches()) {
                return false;
            }
        }
        return true;
    }

    private static boolean isIpv6(String name) {
        if (name.indexOf(':') < 0 || name.length() > 45) {
            return false;
        }
        var maxGroups = 8;
        var address = name;
        var lastColon = name.lastIndexOf(':');
        var tail = name.substring(lastColon + 1);
        if (tail.indexOf('.') >= 0) {
            // embedded IPv4 (e.g. ::ffff:192.168.1.1) occupies the last two groups
            if (!IPV4.matcher(tail).matches()) {
                return false;
            }
            maxGroups = 6;
            address = name.substring(0, lastColon + 1);
            if (!address.endsWith("::")) {
                address = address.substring(0, address.length() - 1);
            }
        }
        var doubleColon = address.indexOf("::");
        if (doubleColon >= 0) {
            if (address.indexOf("::", doubleColon + 1) >= 0) {
                return false;
            }
            var count = countGroups(address.substring(0, doubleColon)) + countGroups(address.substring(doubleColon + 2));
            return count >= 0 && count < maxGroups;
        }
        return countGroups(address) == maxGroups;
    }

    /** Number of valid hex groups in a ':'-separated list, negative if invalid, 0 for the empty string. */
    private static int countGroups(String part) {
        if (part.isEmpty()) {
            return 0;
        }
        var groups = part.split(":", -1);
        for (var group : groups) {
            if (!HEX_GROUP.matcher(group).matches()) {
                return -1000;
            }
        }
        return groups.length;
    }

    private static Set<String> groupNames(ResolvedHost host) {
        var result = new LinkedHashSet<String>();
        if (host.groups() == null) {
            return result;
        }
        for (var group : host.groups()) {
            if (group == null || group.isBlank() || RESERVED_GROUPS.contains(group)) {
                continue;
            }
            result.add(INVALID_GROUP_CHARS.matcher(group).replaceAll("_"));
        }
        return result;
    }

    private Map<String, Object> hostVars(ResolvedHost host, String inventoryName, WorkspaceBundle bundle) {
        var vars = new LinkedHashMap<String, Object>();
        vars.put("resource_id", host.resourceId() == null ? null : host.resourceId().toString());
        vars.put("ansible_host", host.name());

        if (host.local()) {
            vars.put("ansible_connection", "local");
            vars.put("ansible_python_interpreter", "{{ ansible_playbook_python }}");
            return vars;
        }
        if (host.connectionType() == null) {
            throw new IllegalArgumentException("connectionType missing for host " + host.name());
        }

        switch (host.connectionType()) {
            case "winrm" -> {
                vars.put("ansible_connection", "psrp");
                vars.put("ansible_port", host.port());
                vars.put("ansible_user", unsafe(host.username()));
                vars.put("ansible_password", unsafe(host.password()));
                vars.put("ansible_become_method", "runas");
                vars.put("ansible_become_user", unsafe(host.username()));
                vars.put("ansible_become_pass", unsafe(host.password()));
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
                vars.put("ansible_user", unsafe(host.username()));
                vars.put("ansible_shell_type", "cmd");
                vars.put("ansible_become_method", "runas");
                vars.put("ansible_become_user", unsafe(host.username()));
                putSshAuth(host, inventoryName, vars, bundle);
                vars.put("ansible_ssh_common_args", SSH_COMMON_ARGS);
                vars.put("ansible_ssh_retries", 10);
            }
            default -> {
                vars.put("ansible_connection", "ssh");
                vars.put("ansible_port", host.port());
                vars.put("ansible_user", unsafe(host.username()));
                vars.put("ansible_shell_type", "sh");
                vars.put("ansible_python_interpreter", "/usr/bin/python3");
                vars.put("ansible_become_method", "sudo");
                putSshAuth(host, inventoryName, vars, bundle);
                vars.put("ansible_ssh_common_args", SSH_COMMON_ARGS);
                vars.put("ansible_ssh_retries", 10);
            }
        }
        return vars;
    }

    private void putSshAuth(ResolvedHost host, String inventoryName, Map<String, Object> vars, WorkspaceBundle bundle) {
        if (host.privateKey() != null) {
            var keyPath = "ssh/" + inventoryName + ".key";
            var key = host.privateKey().replace("\r\n", "\n");
            if (!key.endsWith("\n")) {
                key = key + "\n";
            }
            bundle.file(keyPath, key, 0600);
            vars.put("ansible_ssh_private_key_file", "/runner/" + keyPath);
        }
        if (host.password() != null) {
            vars.put("ansible_password", unsafe(host.password()));
            vars.put("ansible_become_pass", unsafe(host.password()));
        }
    }

    private static Unsafe unsafe(String value) {
        return value == null ? null : new Unsafe(value);
    }

    private static String toYaml(Object value) {
        var options = new DumperOptions();
        options.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
        options.setIndent(2);
        options.setSplitLines(false);
        options.setWidth(Integer.MAX_VALUE);
        options.setAllowUnicode(true);
        return new Yaml(new InventoryRepresenter(options), options).dump(value);
    }

    /** String value written with Ansible's {@code !unsafe} tag, so it is never templated. */
    record Unsafe(String value) {
    }

    /**
     * Represents {@link Unsafe} as an {@code !unsafe}-tagged scalar (always quoted: the explicit tag disables
     * implicit plain-scalar resolution). Other strings use SnakeYAML's YAML 1.1 rules.
     */
    private static final class InventoryRepresenter extends Representer {

        private static final Tag UNSAFE = new Tag("!unsafe");

        InventoryRepresenter(DumperOptions options) {
            super(options);
            this.representers.put(Unsafe.class,
                    data -> representScalar(UNSAFE, ((Unsafe) data).value(), DumperOptions.ScalarStyle.DOUBLE_QUOTED));
        }
    }
}
