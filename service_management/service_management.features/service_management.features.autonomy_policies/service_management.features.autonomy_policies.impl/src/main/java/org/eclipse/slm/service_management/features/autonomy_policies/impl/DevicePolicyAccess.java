package org.eclipse.slm.service_management.features.autonomy_policies.impl;

import org.eclipse.slm.service_management.features.autonomy_policies.api.exceptions.AutonomyPolicyForbiddenException;
import org.eclipse.slm.service_management.features.change_requests.api.DeviceIdentity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * What a device (realm role {@code slm-device}, e.g. the local guard on an edge device) may do with autonomy policies.
 * A device is bound to its service instance by its token ({@link DeviceIdentity}: client
 * {@code slm-service-<serviceInstanceId>} in claim {@code azp}) and may only read:
 * <ul>
 *     <li>the effective policy of its own instance ({@code GET /effective?serviceInstanceId=<own id>}),</li>
 *     <li>a version of a policy if that version covers its instance,</li>
 *     <li>the autonomy level of a policy covering its instance.</li>
 * </ul>
 * A policy covers the instance if its scope lists the instance, the resource it runs on or its service offering
 * (resolved by the SLM from the instance, see {@link AutonomyPolicyService#resolveTarget}).
 * Everything else is forbidden for devices (HTTP 403): listing, creating, changing, approving or revoking policies,
 * switching the autonomy level of a policy (also lowering it), the global autonomy level, the audit log, dry runs.
 * A device stops autonomy locally (its own emergency stop); lowering the level of a policy for all its targets is done
 * by a person in the SLM. A device token that is not bound to an instance may do nothing.
 * Persons and API keys are not affected by these checks.
 */
@Component
public class DevicePolicyAccess {

    private final AutonomyPolicyService service;

    public DevicePolicyAccess(AutonomyPolicyService service) {
        this.service = service;
    }

    /** Effective policy: a device may only ask for its own instance, and not by resource. */
    public void checkReadEffective(UUID resourceId, UUID serviceInstanceId) {
        var authentication = authentication();
        if (!DeviceIdentity.isDevice(authentication)) {
            return;
        }
        if (resourceId != null || !DeviceIdentity.isBoundTo(authentication, serviceInstanceId)) {
            throw new AutonomyPolicyForbiddenException(
                    "A device may only read the effective autonomy policy of its own service instance");
        }
    }

    /** A version of a policy: a device may read it only if the version covers its instance. */
    public void checkReadVersion(UUID policyId, int version) {
        var authentication = authentication();
        if (!DeviceIdentity.isDevice(authentication)) {
            return;
        }
        var covered = DeviceIdentity.boundServiceInstanceId(authentication)
                .map(instanceId -> service.versionCoversServiceInstance(policyId, version, instanceId))
                .orElse(false);
        if (!covered) {
            throw new AutonomyPolicyForbiddenException(
                    "A device may only read autonomy policies covering its own service instance");
        }
    }

    /** The autonomy level of a policy: a device may read it only if the policy covers its instance. */
    public void checkReadLevel(UUID policyId) {
        var authentication = authentication();
        if (DeviceIdentity.isDevice(authentication)) {
            requireCovering(authentication, policyId);
        }
    }

    private void requireCovering(Authentication authentication, UUID policyId) {
        var covered = DeviceIdentity.boundServiceInstanceId(authentication)
                .map(instanceId -> service.policyCoversServiceInstance(policyId, instanceId))
                .orElse(false);
        if (!covered) {
            throw new AutonomyPolicyForbiddenException(
                    "A device may only access autonomy policies covering its own service instance");
        }
    }

    private static Authentication authentication() {
        return SecurityContextHolder.getContext().getAuthentication();
    }
}
