package org.eclipse.slm.ansible_service.api;

public class AnsibleJobsRestApiConfig {

    public static final String BASE_PATH = "/jobs";

    public static final String TAG = "Jobs";

    /** Header carrying the access token of the calling SLM service (service account). */
    public static final String SERVICE_AUTHORIZATION_HEADER = "X-Slm-Service-Authorization";

    /**
     * Response header of {@code GET /jobs/{jobId}/logs}: set (ISO-8601 instant) when the log retention removed the log
     * of the job; the body is then empty. Same value as {@code AnsibleJobDTO.logsPurgedAt}.
     */
    public static final String LOGS_PURGED_AT_HEADER = "X-Slm-Logs-Purged-At";

    /** Response header of {@code GET /jobs/{jobId}/logs} with the retention (days) that applied when the log was removed. */
    public static final String LOG_RETENTION_DAYS_HEADER = "X-Slm-Log-Retention-Days";
}
