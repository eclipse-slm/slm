package org.eclipse.slm.ansible_service.api;

import io.swagger.v3.oas.annotations.Operation;
import org.eclipse.slm.ansible_service.api.model.AnsibleImageDTO;
import org.eclipse.slm.ansible_service.api.model.AnsibleImagePullRequest;
import org.eclipse.slm.ansible_service.api.model.AnsibleImagePullResponse;
import org.eclipse.slm.ansible_service.api.model.AnsibleServiceStatusDTO;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;

import java.util.List;

/** Administration of the ansible_service. All endpoints need the admin role and are scoped to the caller's issuer. */
public interface AnsibleAdminRestApi {

    @RequestMapping(value = "/status", method = RequestMethod.GET)
    @Operation(summary = "Job counts and non-secret configuration of the service (admin only)")
    ResponseEntity<AnsibleServiceStatusDTO> getStatus();

    @RequestMapping(value = "/images", method = RequestMethod.GET)
    @Operation(summary = "Default image and images used by jobs in the last 30 days, with their local presence (admin only)")
    ResponseEntity<List<AnsibleImageDTO>> getImages();

    @RequestMapping(value = "/images/pull", method = RequestMethod.POST)
    @Operation(summary = "Pull an allowed execution environment image asynchronously (admin only)")
    ResponseEntity<AnsibleImagePullResponse> pullImage(@RequestBody AnsibleImagePullRequest request);
}
