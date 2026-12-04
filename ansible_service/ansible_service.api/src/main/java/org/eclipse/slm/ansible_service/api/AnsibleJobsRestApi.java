package org.eclipse.slm.ansible_service.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.eclipse.slm.ansible_service.api.model.*;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface AnsibleJobsRestApi {

    @RequestMapping(value = "", method = RequestMethod.POST)
    @Operation(summary = "Create and start an Ansible job (SLM services only)")
    ResponseEntity<AnsibleJobDTO> createJob(
            @Parameter(description = "Access token of the calling SLM service", required = true)
            @RequestHeader(name = AnsibleJobsRestApiConfig.SERVICE_AUTHORIZATION_HEADER, required = false) String serviceAuthorization,
            @RequestBody AnsibleJobCreateRequest request);

    @RequestMapping(value = "", method = RequestMethod.GET)
    @Operation(summary = "List jobs visible to the caller")
    List<AnsibleJobDTO> getJobs(
            @RequestParam(name = "resourceId", required = false) UUID resourceId,
            @RequestParam(name = "status", required = false) AnsibleJobStatus status,
            @Parameter(description = "Owner (subject) of the jobs; only evaluated for admins, others always see their own jobs")
            @RequestParam(name = "user", required = false) String user,
            @Parameter(description = "Only jobs created at or after this instant (ISO-8601)")
            @RequestParam(name = "since", required = false) Instant since);

    @RequestMapping(value = "/{jobId}", method = RequestMethod.GET)
    @Operation(summary = "Get job by id")
    ResponseEntity<AnsibleJobDTO> getJob(@PathVariable(name = "jobId") UUID jobId);

    @RequestMapping(value = "/{jobId}/logs", method = RequestMethod.GET, produces = "text/plain")
    @Operation(summary = "Get complete (masked) log of a job",
            description = "If the log retention removed the log of the finished job, the body is empty and the headers "
                    + AnsibleJobsRestApiConfig.LOGS_PURGED_AT_HEADER + " (time of the removal) and "
                    + AnsibleJobsRestApiConfig.LOG_RETENTION_DAYS_HEADER + " (retention that applied) are set; the "
                    + "job's logsPurgedAt carries the same information.")
    @ApiResponse(responseCode = "200", description = "Log text (empty if the log was removed by the log retention)",
            headers = {
                    @Header(name = AnsibleJobsRestApiConfig.LOGS_PURGED_AT_HEADER,
                            description = "ISO-8601 time the log retention removed the log; absent while the log exists"),
                    @Header(name = AnsibleJobsRestApiConfig.LOG_RETENTION_DAYS_HEADER,
                            description = "Log retention in days that applied when the log was removed")
            })
    ResponseEntity<String> getJobLogs(@PathVariable(name = "jobId") UUID jobId);

    @RequestMapping(value = "/{jobId}/events", method = RequestMethod.GET)
    @Operation(summary = "Get structured events of a job")
    ResponseEntity<List<AnsibleJobEventDTO>> getJobEvents(@PathVariable(name = "jobId") UUID jobId);

    @RequestMapping(value = "/{jobId}/cancel", method = RequestMethod.POST)
    @Operation(summary = "Cancel a job")
    ResponseEntity<AnsibleJobDTO> cancelJob(@PathVariable(name = "jobId") UUID jobId);
}
