package org.eclipse.slm.resource_management.features.device_integration.discovery.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

import java.util.UUID;

/**
 * A device found by a discovery job. Each job has its own results, the same device found by several jobs has one
 * result per job (same {@link #resourceId}, different {@link #resultId}).
 */
@Entity
@Table(name = "discovered_resource", indexes = {
        @Index(name = "idx_discovered_resource_job", columnList = "discovery_job_id"),
        @Index(name = "idx_discovered_resource_resource", columnList = "resource_id")
})
public class DiscoveredResource {

    @Id
    @Column(name = "result_id", length = 36, nullable = false)
    private UUID resultId = UUID.randomUUID();

    @Column(name = "discovery_job_id", length = 36, nullable = false)
    private UUID discoveryJobId;

    /** Id of the asset as reported by the driver. */
    @Column(name = "asset_id")
    private String assetId;

    /** Id of the resource the device becomes when onboarded, derived from driver instance and asset id. */
    @Column(name = "resource_id", length = 36)
    private UUID resourceId;

    private String name = "N/A";

    private String serialNumber = "N/A";

    private String manufacturerName = "N/A";

    private String productName = "N/A";

    private String ipAddress = "N/A";

    private String macAddress = "N/A";

    private String firmwareVersion = "N/A";

    @Column(columnDefinition = "LONGTEXT")
    private String connectionParameters = "";

    public DiscoveredResource() {
    }

    private DiscoveredResource(Builder builder) {
        this.assetId = builder.assetId;
        this.resourceId = builder.resourceId;
        this.name = builder.name;
        this.serialNumber = builder.serialNumber;
        this.manufacturerName = builder.manufacturerName;
        this.productName = builder.productName;
        this.ipAddress = builder.ipAddress;
        this.macAddress = builder.macAddress;
        this.firmwareVersion = builder.firmwareVersion;
        this.connectionParameters = builder.connectionParameters;
    }

    public UUID getResultId() {
        return resultId;
    }

    public void setResultId(UUID resultId) {
        this.resultId = resultId;
    }

    public UUID getDiscoveryJobId() {
        return discoveryJobId;
    }

    public void setDiscoveryJobId(UUID discoveryJobId) {
        this.discoveryJobId = discoveryJobId;
    }

    public String getAssetId() {
        return assetId;
    }

    public void setAssetId(String assetId) {
        this.assetId = assetId;
    }

    public UUID getResourceId() {
        return resourceId;
    }

    public void setResourceId(UUID resourceId) {
        this.resourceId = resourceId;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getSerialNumber() {
        return serialNumber;
    }

    public void setSerialNumber(String serialNumber) {
        this.serialNumber = serialNumber;
    }

    public String getManufacturerName() {
        return manufacturerName;
    }

    public void setManufacturerName(String manufacturerName) {
        this.manufacturerName = manufacturerName;
    }

    public String getProductName() {
        return productName;
    }

    public void setProductName(String productName) {
        this.productName = productName;
    }

    public String getIpAddress() {
        return ipAddress;
    }

    public void setIpAddress(String ipAddress) {
        this.ipAddress = ipAddress;
    }

    public String getMacAddress() {
        return macAddress;
    }

    public void setMacAddress(String macAddress) {
        this.macAddress = macAddress;
    }

    public String getFirmwareVersion() {
        return firmwareVersion;
    }

    public void setFirmwareVersion(String firmwareVersion) {
        this.firmwareVersion = firmwareVersion;
    }

    public String getConnectionParameters() {
        return connectionParameters;
    }

    public void setConnectionParameters(String connectionParameters) {
        this.connectionParameters = connectionParameters;
    }

    public static class Builder {

        private String assetId;
        private UUID resourceId;
        private String name = "N/A";
        private String serialNumber = "N/A";
        private String manufacturerName = "N/A";
        private String productName = "N/A";
        private String ipAddress = "N/A";
        private String macAddress = "N/A";
        private String firmwareVersion = "N/A";
        private String connectionParameters = "";

        public Builder assetId(String assetId) {
            this.assetId = assetId;
            return this;
        }

        public Builder resourceId(UUID resourceId) {
            this.resourceId = resourceId;
            return this;
        }

        public Builder name(String name) {
            this.name = name;
            return this;
        }

        public Builder serialNumber(String serialNumber) {
            this.serialNumber = serialNumber;
            return this;
        }

        public Builder manufacturerName(String manufacturerName) {
            this.manufacturerName = manufacturerName;
            return this;
        }

        public Builder productName(String productName) {
            this.productName = productName;
            return this;
        }

        public Builder ipAddress(String ipAddress) {
            this.ipAddress = ipAddress;
            return this;
        }

        public Builder macAddress(String macAddress) {
            this.macAddress = macAddress;
            return this;
        }

        public Builder firmwareVersion(String firmwareVersion) {
            this.firmwareVersion = firmwareVersion;
            return this;
        }

        public Builder connectionParameters(String connectionParameters) {
            this.connectionParameters = connectionParameters;
            return this;
        }

        public DiscoveredResource build() {
            return new DiscoveredResource(this);
        }
    }

}
