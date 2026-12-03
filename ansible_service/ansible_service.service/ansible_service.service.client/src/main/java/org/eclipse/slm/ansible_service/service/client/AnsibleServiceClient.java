package org.eclipse.slm.ansible_service.service.client;

import feign.Request;
import feign.Retryer;
import org.eclipse.slm.ansible_service.api.AnsibleJobsRestApiConfig;
import org.eclipse.slm.common.parent.client.AbstractApiClient;
import org.eclipse.slm.common.restclient.feign.auth.AuthRequestInterceptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.cloud.openfeign.support.FeignHttpMessageConverters;

import java.util.concurrent.TimeUnit;

/**
 * Client of the ansible_service.
 *
 * <p>The jobs client uses bounded timeouts ({@link #JOBS_OPTIONS}: connect 3 s, read 60 s) and never retries
 * ({@link #JOBS_RETRYER}): {@code POST /jobs} is not idempotent, a re-sent request after e.g. a read timeout could
 * create the job twice. Callers must never re-send {@code POST /jobs} automatically either; a failure whose outcome is
 * unknown is reported as {@link AnsibleJobRejectedException#isOutcomeUnknown()} by {@link AnsibleJobSubmitter}. The
 * read timeout (60 s) must exceed the service's {@code ansible-service.jobs.resolve-timeout-seconds} (default 30 s),
 * because the job's context is resolved synchronously while the request is open.
 */
public class AnsibleServiceClient extends AbstractApiClient {

    /** Timeouts of the jobs client: connect 3 s, read 60 s (> {@code ansible-service.jobs.resolve-timeout-seconds}). */
    public static final Request.Options JOBS_OPTIONS =
            new Request.Options(3, TimeUnit.SECONDS, 60, TimeUnit.SECONDS, true);
    /** The jobs client never retries: {@code POST /jobs} must not be sent twice. */
    public static final Retryer JOBS_RETRYER = Retryer.NEVER_RETRY;

    private final AnsibleJobsApiClient jobs;

    public AnsibleServiceClient(String baseUrl, ObjectProvider<FeignHttpMessageConverters> messageConverters,
                                AuthRequestInterceptor authRequestInterceptor) {
        this(baseUrl, messageConverters, authRequestInterceptor, JOBS_OPTIONS);
    }

    /** @param jobsOptions timeouts of the jobs client (tests); the client never retries */
    AnsibleServiceClient(String baseUrl, ObjectProvider<FeignHttpMessageConverters> messageConverters,
                         AuthRequestInterceptor authRequestInterceptor, Request.Options jobsOptions) {
        super(baseUrl, messageConverters, authRequestInterceptor);
        this.jobs = buildFeignClient(AnsibleJobsApiClient.class, this.baseUrl + AnsibleJobsRestApiConfig.BASE_PATH,
                jobsOptions, JOBS_RETRYER);
    }

    public AnsibleJobsApiClient jobs() {
        return jobs;
    }

    /** Base URL of the ansible_service instance (including its context path). */
    public String getBaseUrl() {
        return this.baseUrl;
    }
}
