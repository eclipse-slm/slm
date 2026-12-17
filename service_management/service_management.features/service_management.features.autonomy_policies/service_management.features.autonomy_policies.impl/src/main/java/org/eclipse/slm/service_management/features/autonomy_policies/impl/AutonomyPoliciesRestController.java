package org.eclipse.slm.service_management.features.autonomy_policies.impl;

import io.swagger.v3.oas.annotations.tags.Tag;
import org.eclipse.slm.common.restserver.annotations.AuthorizedAsSlmUserOrApiKey;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyAuditEntry;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyEvaluation;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyLevelState;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyLevelUpdate;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPoliciesRestApi;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPoliciesRestApiConfig;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicy;
import tools.jackson.databind.JsonNode;
import org.eclipse.slm.service_management.features.autonomy_policies.api.ChangeProposal;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping(AutonomyPoliciesRestApiConfig.BASE_PATH)
@Tag(name = AutonomyPoliciesRestApiConfig.TAG)
@AuthorizedAsSlmUserOrApiKey
public class AutonomyPoliciesRestController implements AutonomyPoliciesRestApi {

    private final AutonomyPolicyService service;

    public AutonomyPoliciesRestController(AutonomyPolicyService service) {
        this.service = service;
    }

    @Override
    public ResponseEntity<List<AutonomyPolicy>> getAutonomyPolicies() {
        return ResponseEntity.ok(service.getLatestVersions());
    }

    @Override
    public ResponseEntity<AutonomyPolicy> createAutonomyPolicy(JsonNode spec) {
        return ResponseEntity.ok(service.create(PolicyJson.fromJsonStrict(spec)));
    }

    @Override
    public ResponseEntity<String> getAutonomyPolicySchema() {
        try (var in = getClass().getClassLoader().getResourceAsStream(AutonomyPoliciesRestApiConfig.SCHEMA_RESOURCE)) {
            if (in == null) {
                return ResponseEntity.notFound().build();
            }
            return ResponseEntity.ok(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read the autonomy policy schema", e);
        }
    }

    @Override
    public ResponseEntity<AutonomyPolicy> getEffectiveAutonomyPolicy(UUID resourceId, UUID serviceInstanceId) {
        return service.getEffectivePolicy(resourceId, serviceInstanceId)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    @Override
    public ResponseEntity<AutonomyEvaluation> evaluateChangeProposal(ChangeProposal proposal) {
        return ResponseEntity.ok(service.evaluate(proposal.asDryRun(), true));
    }

    @Override
    public ResponseEntity<List<AutonomyPolicy>> getAutonomyPolicyVersions(UUID policyId) {
        return ResponseEntity.ok(service.getVersions(policyId));
    }

    @Override
    public ResponseEntity<AutonomyPolicy> getAutonomyPolicyVersion(UUID policyId, int version) {
        return ResponseEntity.ok(service.getVersion(policyId, version));
    }

    @Override
    public ResponseEntity<AutonomyPolicy> updateAutonomyPolicyDraft(UUID policyId, JsonNode spec) {
        return ResponseEntity.ok(service.updateDraft(policyId, PolicyJson.fromJsonStrict(spec)));
    }

    @Override
    public ResponseEntity<AutonomyPolicy> approveAutonomyPolicyVersion(UUID policyId, int version, String contentHash) {
        return ResponseEntity.ok(service.approve(policyId, version, contentHash));
    }

    @Override
    public ResponseEntity<AutonomyPolicy> revokeAutonomyPolicy(UUID policyId, String reason) {
        return ResponseEntity.ok(service.revoke(policyId, reason));
    }

    @Override
    public ResponseEntity<AutonomyLevelState> getGlobalAutonomyLevel() {
        return ResponseEntity.ok(service.getGlobalLevel());
    }

    @Override
    public ResponseEntity<AutonomyLevelState> setGlobalAutonomyLevel(AutonomyLevelUpdate update) {
        return ResponseEntity.ok(service.setGlobalLevel(update.level(), update.reason()));
    }

    @Override
    public ResponseEntity<AutonomyLevelState> getAutonomyLevel(UUID policyId) {
        return ResponseEntity.ok(service.getLevel(policyId));
    }

    @Override
    public ResponseEntity<AutonomyLevelState> setAutonomyLevel(UUID policyId, AutonomyLevelUpdate update) {
        return ResponseEntity.ok(service.setLevel(policyId, update.level(), update.reason()));
    }

    @Override
    public ResponseEntity<List<AutonomyAuditEntry>> getAutonomyPolicyAudit(UUID policyId) {
        return ResponseEntity.ok(service.getAudit(policyId));
    }
}
