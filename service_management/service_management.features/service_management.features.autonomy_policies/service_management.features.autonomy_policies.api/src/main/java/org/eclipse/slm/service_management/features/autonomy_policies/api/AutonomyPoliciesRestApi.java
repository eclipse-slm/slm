package org.eclipse.slm.service_management.features.autonomy_policies.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import tools.jackson.databind.JsonNode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;
import java.util.UUID;

/**
 * Policies are sent as raw JSON and read strictly by the service: an unknown field (e.g. a typo) is rejected instead of
 * silently dropping the restriction it was meant to express.
 */
public interface AutonomyPoliciesRestApi {


    @RequestMapping(value = "", method = RequestMethod.GET, produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Get the latest version of every autonomy policy")
    ResponseEntity<List<AutonomyPolicy>> getAutonomyPolicies();

    @RequestMapping(value = "", method = RequestMethod.POST, produces = MediaType.APPLICATION_JSON_VALUE,
            consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Create an autonomy policy (version 1 as draft)")
    ResponseEntity<AutonomyPolicy> createAutonomyPolicy(
            @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true, content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = AutonomyPolicySpec.class)))
            @RequestBody JsonNode spec);

    @RequestMapping(value = "/schema", method = RequestMethod.GET, produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Get the JSON schema of an autonomy policy")
    ResponseEntity<String> getAutonomyPolicySchema();

    @RequestMapping(value = "/effective", method = RequestMethod.GET, produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Get the approved autonomy policy covering a resource or service instance, if any",
            description = "A policy covers a service instance if its scope lists the instance, the resource it runs "
                    + "on or its service offering (resource and offering are taken from the instance). No content if "
                    + "no approved policy or more than one covers the target. A device (realm role slm-device, token "
                    + "of the instance's own client slm-service-<serviceInstanceId>, claim azp) may call it only with "
                    + "serviceInstanceId = its own instance and without resourceId, otherwise 403. For a device, no "
                    + "content means 'unknown', not 'no restriction': more than one covering policy also gives no "
                    + "content. A guard must then behave restrictively.")
    ResponseEntity<AutonomyPolicy> getEffectiveAutonomyPolicy(
            @RequestParam(name = "resourceId", required = false) UUID resourceId,
            @RequestParam(name = "serviceInstanceId", required = false) UUID serviceInstanceId);

    @RequestMapping(value = "/evaluate", method = RequestMethod.POST, produces = MediaType.APPLICATION_JSON_VALUE,
            consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Dry run: would this change proposal be approved automatically, and if not, why",
            description = "For a target service instance, its resource and service offering are taken from the "
                    + "instance, as for a change request.")
    ResponseEntity<AutonomyEvaluation> evaluateChangeProposal(@RequestBody ChangeProposal proposal);

    @RequestMapping(value = "/global-autonomy-level", method = RequestMethod.GET,
            produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Get the global autonomy level, the upper bound for the level of every policy")
    ResponseEntity<AutonomyLevelState> getGlobalAutonomyLevel();

    @RequestMapping(value = "/global-autonomy-level", method = RequestMethod.PUT,
            produces = MediaType.APPLICATION_JSON_VALUE, consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Switch the global autonomy level; PROPOSE_ONLY is the global kill switch (raising it needs "
            + "an SLM admin)")
    ResponseEntity<AutonomyLevelState> setGlobalAutonomyLevel(@RequestBody AutonomyLevelUpdate update);

    @RequestMapping(value = "/{policyId}/versions", method = RequestMethod.GET, produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Get all versions of an autonomy policy")
    ResponseEntity<List<AutonomyPolicy>> getAutonomyPolicyVersions(@PathVariable(name = "policyId") UUID policyId);

    @RequestMapping(value = "/{policyId}/versions/{version}", method = RequestMethod.GET,
            produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Get one version of an autonomy policy",
            description = "A device (realm role slm-device) may read a version only if its scope lists the device's "
                    + "own service instance, the resource it runs on or its service offering, otherwise 403.")
    ResponseEntity<AutonomyPolicy> getAutonomyPolicyVersion(@PathVariable(name = "policyId") UUID policyId,
                                                            @PathVariable(name = "version") int version);

    @RequestMapping(value = "/{policyId}/draft", method = RequestMethod.PUT, produces = MediaType.APPLICATION_JSON_VALUE,
            consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Update the draft of an autonomy policy; creates a new draft version if the latest is approved")
    ResponseEntity<AutonomyPolicy> updateAutonomyPolicyDraft(@PathVariable(name = "policyId") UUID policyId,
            @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true, content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = AutonomyPolicySpec.class)))
            @RequestBody JsonNode spec);

    @RequestMapping(value = "/{policyId}/versions/{version}/approve", method = RequestMethod.POST,
            produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Approve a draft version; supersedes the previously approved version. contentHash must be the "
            + "hash of the draft the approver reviewed, so a draft changed in the meantime is not approved")
    ResponseEntity<AutonomyPolicy> approveAutonomyPolicyVersion(@PathVariable(name = "policyId") UUID policyId,
                                                                @PathVariable(name = "version") int version,
                                                                @RequestParam(name = "contentHash") String contentHash);

    @RequestMapping(value = "/{policyId}/revoke", method = RequestMethod.POST, produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Revoke the approved version of an autonomy policy; its targets fall back to human approval")
    ResponseEntity<AutonomyPolicy> revokeAutonomyPolicy(@PathVariable(name = "policyId") UUID policyId,
                                                        @RequestParam(name = "reason", required = false) String reason);

    @RequestMapping(value = "/{policyId}/autonomy-level", method = RequestMethod.GET,
            produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Get the autonomy level of the targets of a policy",
            description = "A device (realm role slm-device) may read it only if the policy (its approved version, or "
                    + "the latest one if none is approved) covers the device's own service instance, otherwise 403.")
    ResponseEntity<AutonomyLevelState> getAutonomyLevel(@PathVariable(name = "policyId") UUID policyId);

    @RequestMapping(value = "/{policyId}/autonomy-level", method = RequestMethod.PUT,
            produces = MediaType.APPLICATION_JSON_VALUE, consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Switch the autonomy level; lowering it to PROPOSE_ONLY is the kill switch",
            description = "A device (realm role slm-device) may only lower the level of a policy covering its own "
                    + "service instance, never raise it (403). The level belongs to the whole policy: lowering it "
                    + "switches autonomy off for every resource and service instance the policy covers, not only for "
                    + "the device's instance. Audited and notified like a change by a person, with the device's "
                    + "client slm-service-<serviceInstanceId> as actor. All other operations of this API are denied "
                    + "to devices.")
    ResponseEntity<AutonomyLevelState> setAutonomyLevel(@PathVariable(name = "policyId") UUID policyId,
                                                        @RequestBody AutonomyLevelUpdate update);

    @RequestMapping(value = "/{policyId}/audit", method = RequestMethod.GET, produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Get the audit log of an autonomy policy")
    ResponseEntity<List<AutonomyAuditEntry>> getAutonomyPolicyAudit(@PathVariable(name = "policyId") UUID policyId);
}
