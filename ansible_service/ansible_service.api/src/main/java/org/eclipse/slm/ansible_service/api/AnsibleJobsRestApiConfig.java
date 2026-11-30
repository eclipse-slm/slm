package org.eclipse.slm.ansible_service.api;

public class AnsibleJobsRestApiConfig {

    public static final String BASE_PATH = "/jobs";

    public static final String TAG = "Jobs";

    /** Header carrying the access token of the calling SLM service (service account). */
    public static final String SERVICE_AUTHORIZATION_HEADER = "X-Slm-Service-Authorization";
}
