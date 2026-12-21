package org.eclipse.slm.resource_management.common.target_runtime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

/** The stored target runtime of a resource (one row per resource, replaced by every probe). */
@Entity
@Table(name = "target_runtimes")
public class TargetRuntimeEntity {

    @Id
    @Column(name = "resource_id", length = 36, nullable = false)
    private UUID resourceId;

    /** JSON list of {@link TargetRuntime.PythonInterpreter}. */
    @Column(name = "python_interpreters", columnDefinition = "TEXT")
    private String pythonInterpreters;

    @Column(name = "os_id")
    private String osId;

    @Column(name = "os_version_id")
    private String osVersionId;

    @Column(name = "os_pretty_name")
    private String osPrettyName;

    @Column(name = "architecture")
    private String architecture;

    @Column(name = "init_system")
    private String initSystem;

    @Column(name = "systemd_version")
    private String systemdVersion;

    @Column(name = "probed_at", nullable = false)
    private Instant probedAt;

    public UUID getResourceId() { return resourceId; }
    public void setResourceId(UUID resourceId) { this.resourceId = resourceId; }
    public String getPythonInterpreters() { return pythonInterpreters; }
    public void setPythonInterpreters(String pythonInterpreters) { this.pythonInterpreters = pythonInterpreters; }
    public String getOsId() { return osId; }
    public void setOsId(String osId) { this.osId = osId; }
    public String getOsVersionId() { return osVersionId; }
    public void setOsVersionId(String osVersionId) { this.osVersionId = osVersionId; }
    public String getOsPrettyName() { return osPrettyName; }
    public void setOsPrettyName(String osPrettyName) { this.osPrettyName = osPrettyName; }
    public String getArchitecture() { return architecture; }
    public void setArchitecture(String architecture) { this.architecture = architecture; }
    public String getInitSystem() { return initSystem; }
    public void setInitSystem(String initSystem) { this.initSystem = initSystem; }
    public String getSystemdVersion() { return systemdVersion; }
    public void setSystemdVersion(String systemdVersion) { this.systemdVersion = systemdVersion; }
    public Instant getProbedAt() { return probedAt; }
    public void setProbedAt(Instant probedAt) { this.probedAt = probedAt; }
}
