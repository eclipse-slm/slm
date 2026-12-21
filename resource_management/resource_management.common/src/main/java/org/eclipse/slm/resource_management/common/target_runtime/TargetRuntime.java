package org.eclipse.slm.resource_management.common.target_runtime;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * What a resource offers to Ansible jobs, as reported by the target runtime probe (submodel {@code TargetRuntime}):
 * Python interpreters, operating system, architecture and init system. Fields the probe could not read are null.
 *
 * @param resourceId         the resource
 * @param pythonInterpreters interpreters found on the target, in the order of the probe
 * @param osId               {@code ID} of {@code /etc/os-release}, e.g. {@code debian}
 * @param osVersionId        {@code VERSION_ID} of {@code /etc/os-release}, e.g. {@code 12}
 * @param osPrettyName       {@code PRETTY_NAME} of {@code /etc/os-release}
 * @param architecture       {@code uname -m}, e.g. {@code aarch64}
 * @param initSystem         command of PID 1, e.g. {@code systemd}
 * @param systemdVersion     version of systemd, e.g. {@code 252}
 * @param probedAt           when the result was stored
 */
public record TargetRuntime(UUID resourceId, List<PythonInterpreter> pythonInterpreters, String osId,
                            String osVersionId, String osPrettyName, String architecture, String initSystem,
                            String systemdVersion, Instant probedAt) {

    /** Fact key of the Python versions in {@link ImageVariant#requires()}. */
    public static final String FACT_PYTHON = "python";

    public TargetRuntime {
        pythonInterpreters = pythonInterpreters == null ? List.of() : List.copyOf(pythonInterpreters);
    }

    /**
     * A Python interpreter of the target.
     *
     * @param path    absolute path, e.g. {@code /usr/bin/python3}
     * @param version full version, e.g. {@code 3.11.2}
     */
    public record PythonInterpreter(String path, String version) {
    }

    /** The Python versions of all interpreters (several interpreters can have the same version). */
    public List<String> pythonVersions() {
        return pythonInterpreters.stream().map(PythonInterpreter::version).filter(v -> v != null && !v.isBlank())
                .distinct().toList();
    }

    /**
     * The single-valued facts by the key used in {@link ImageVariant#requires()} (the names of the probe), without
     * {@value #FACT_PYTHON} which has several values. Facts the probe did not report are missing.
     */
    public Map<String, String> facts() {
        var facts = new LinkedHashMap<String, String>();
        putIfPresent(facts, "os_id", osId);
        putIfPresent(facts, "os_version_id", osVersionId);
        putIfPresent(facts, "architecture", architecture);
        putIfPresent(facts, "init_system", initSystem);
        putIfPresent(facts, "systemd_version", systemdVersion);
        return facts;
    }

    private static void putIfPresent(Map<String, String> map, String key, String value) {
        if (value != null && !value.isBlank()) {
            map.put(key, value);
        }
    }
}
