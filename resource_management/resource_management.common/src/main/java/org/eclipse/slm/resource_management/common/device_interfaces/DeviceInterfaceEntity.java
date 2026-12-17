package org.eclipse.slm.resource_management.common.device_interfaces;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.util.UUID;

/** An interface of a resource that was entered directly (API or UI), not reported by a capability. */
@Entity
@Table(name = "device_interfaces",
        uniqueConstraints = @UniqueConstraint(columnNames = {"resource_id", "name"}),
        indexes = @Index(columnList = "resource_id"))
public class DeviceInterfaceEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "resource_id", nullable = false)
    private UUID resourceId;

    @Column(nullable = false, length = 32)
    private String name;

    private String title;

    @Column(nullable = false, length = 16)
    private String protocol;

    private String host;

    @Column(nullable = false)
    private int port;

    private String path;

    private String contentType;

    @Column(nullable = false, length = 8)
    private String security;

    /** JSON list of IRIs. */
    @Column(columnDefinition = "TEXT")
    private String purposes;

    /** JSON list of {@link DeviceInterface.DataPoint}. */
    @Column(columnDefinition = "TEXT")
    private String dataPoints;

    public UUID getId() { return id; }
    public UUID getResourceId() { return resourceId; }
    public void setResourceId(UUID resourceId) { this.resourceId = resourceId; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getProtocol() { return protocol; }
    public void setProtocol(String protocol) { this.protocol = protocol; }
    public String getHost() { return host; }
    public void setHost(String host) { this.host = host; }
    public int getPort() { return port; }
    public void setPort(int port) { this.port = port; }
    public String getPath() { return path; }
    public void setPath(String path) { this.path = path; }
    public String getContentType() { return contentType; }
    public void setContentType(String contentType) { this.contentType = contentType; }
    public String getSecurity() { return security; }
    public void setSecurity(String security) { this.security = security; }
    public String getPurposes() { return purposes; }
    public void setPurposes(String purposes) { this.purposes = purposes; }
    public String getDataPoints() { return dataPoints; }
    public void setDataPoints(String dataPoints) { this.dataPoints = dataPoints; }
}
