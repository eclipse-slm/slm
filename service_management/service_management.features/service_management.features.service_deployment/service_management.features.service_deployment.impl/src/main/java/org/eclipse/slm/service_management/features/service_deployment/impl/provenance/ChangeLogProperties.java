package org.eclipse.slm.service_management.features.service_deployment.impl.provenance;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/** Retention of the change log (property prefix {@code service-management.change-log}). A value of 0 disables that rule. */
@ConfigurationProperties(prefix = "service-management.change-log")
public class ChangeLogProperties {

    /** Entries of a live instance older than this are pruned (the hash chain is kept verifiable via an anchor). */
    private Duration retention = Duration.ofDays(365);

    /** The newest entries of an instance are never pruned, however old. */
    private int minEntriesKept = 50;

    /** Log and AAS of an undeployed instance are deleted this long after the undeployment. */
    private Duration undeployedRetention = Duration.ofDays(730);

    /** The AAS submodel of an instance shows only this many of the newest entries (all stay available through the REST API). */
    private int submodelEntries = 100;

    /**
     * How long the AAS submodel may reuse a successful chain verification of an instance whose log did not change
     * (same entry count and head hash). Verifying walks the whole log; the REST endpoint {@code /verify} always
     * recomputes. {@code 0} verifies on every read.
     */
    private Duration chainValidCache = Duration.ofMinutes(1);

    /** Attempts of one append when other replicas append to the same log at the same time (unique sequence conflict). */
    private int appendAttempts = 10;

    /** Entries read per database round trip when verifying or pruning a log. */
    private int chunkSize = 500;

    /** Cron expression of the retention job. */
    private String retentionCron = "0 30 3 * * *";

    public int getSubmodelEntries() { return submodelEntries; }
    public void setSubmodelEntries(int submodelEntries) { this.submodelEntries = Math.max(1, submodelEntries); }
    public Duration getChainValidCache() { return chainValidCache; }
    public void setChainValidCache(Duration chainValidCache) { this.chainValidCache = chainValidCache; }
    public int getAppendAttempts() { return appendAttempts; }
    public void setAppendAttempts(int appendAttempts) { this.appendAttempts = Math.max(1, appendAttempts); }
    public int getChunkSize() { return chunkSize; }
    public void setChunkSize(int chunkSize) { this.chunkSize = Math.max(10, chunkSize); }
    public Duration getRetention() { return retention; }
    public void setRetention(Duration retention) { this.retention = retention; }
    public int getMinEntriesKept() { return minEntriesKept; }
    public void setMinEntriesKept(int minEntriesKept) { this.minEntriesKept = minEntriesKept; }
    public Duration getUndeployedRetention() { return undeployedRetention; }
    public void setUndeployedRetention(Duration undeployedRetention) { this.undeployedRetention = undeployedRetention; }
    public String getRetentionCron() { return retentionCron; }
    public void setRetentionCron(String retentionCron) { this.retentionCron = retentionCron; }
}
