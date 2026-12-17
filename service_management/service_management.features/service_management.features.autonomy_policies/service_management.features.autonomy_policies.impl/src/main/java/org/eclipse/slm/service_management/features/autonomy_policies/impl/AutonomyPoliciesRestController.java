package org.eclipse.slm.service_management.features.autonomy_policies.impl;

import io.swagger.v3.oas.annotations.tags.Tag;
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
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

/**
 * Autonomy policies. Persons with the role {@code slm-user} and API keys may call every operation (the service checks
 * who may approve, revoke or raise autonomy). Devices (role {@code slm-device}, bound to their service instance by the
 * token, see {@link DevicePolicyAccess}) may only call the operations annotated with {@link #DEVICE_ACCESS}, within the
 * limits of {@link DevicePolicyAccess}; every other operation is denied to them by the class-level rule, also if the
 * token had {@code slm-user} as well.
 */
@RestController
@RequestMapping(AutonomyPoliciesRestApiConfig.BASE_PATH)
@Tag(name = AutonomyPoliciesRestApiConfig.TAG)
@PreAuthorize(AutonomyPoliciesRestController.USER_OR_API_KEY_NOT_DEVICE)
public class AutonomyPoliciesRestController implements AutonomyPoliciesRestApi {

    /** Default of all operations: a person ({@code slm-user}) or an API key, never a device. */
    static final String USER_OR_API_KEY_NOT_DEVICE =
            "(hasRole('slm-user') or hasAuthority('API_KEY')) and !hasRole('slm-device')";

    /** Operations a device may call as well; {@link DevicePolicyAccess} restricts them to its own service instance. */
    static final String DEVICE_ACCESS = "hasRole('slm-user') or hasAuthority('API_KEY') or hasRole('slm-device')";

    private final AutonomyPolicyService service;

    private final DevicePolicyAccess deviceAccess;

    public AutonomyPoliciesRestController(AutonomyPolicyService service, DevicePolicyAccess deviceAccess) {
        this.service = service;
        this.deviceAccess = deviceAccess;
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
    @PreAuthorize(DEVICE_ACCESS)
    public ResponseEntity<AutonomyPolicy> getEffectiveAutonomyPolicy(UUID resourceId, UUID serviceInstanceId) {
        deviceAccess.checkReadEffective(resourceId, serviceInstanceId);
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
    @PreAuthorize(DEVICE_ACCESS)
    public ResponseEntity<AutonomyPolicy> getAutonomyPolicyVersion(UUID policyId, int version) {
        deviceAccess.checkReadVersion(policyId, version);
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
    @PreAuthorize(DEVICE_ACCESS)
    public ResponseEntity<AutonomyLevelState> getAutonomyLevel(UUID policyId) {
        deviceAccess.checkReadLevel(policyId);
        return ResponseEntity.ok(service.getLevel(policyId));
    }

    @Override
    @PreAuthorize(DEVICE_ACCESS)
    public ResponseEntity<AutonomyLevelState> setAutonomyLevel(UUID policyId, AutonomyLevelUpdate update) {
        deviceAccess.checkSetLevel(policyId, update.level());
        return ResponseEntity.ok(service.setLevel(policyId, update.level(), update.reason()));
    }

    @Override
    public ResponseEntity<List<AutonomyAuditEntry>> getAutonomyPolicyAudit(UUID policyId) {
        return ResponseEntity.ok(service.getAudit(policyId));
    }
}
