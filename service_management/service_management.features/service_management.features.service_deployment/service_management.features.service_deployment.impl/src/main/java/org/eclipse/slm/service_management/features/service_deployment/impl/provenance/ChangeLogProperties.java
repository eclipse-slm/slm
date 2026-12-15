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

    /** Cron expression of the retention job. */
    private String retentionCron = "0 30 3 * * *";

    public Duration getRetention() { return retention; }
    public void setRetention(Duration retention) { this.retention = retention; }
    public int getMinEntriesKept() { return minEntriesKept; }
    public void setMinEntriesKept(int minEntriesKept) { this.minEntriesKept = minEntriesKept; }
    public Duration getUndeployedRetention() { return undeployedRetention; }
    public void setUndeployedRetention(Duration undeployedRetention) { this.undeployedRetention = undeployedRetention; }
    public String getRetentionCron() { return retentionCron; }
    public void setRetentionCron(String retentionCron) { this.retentionCron = retentionCron; }
}
