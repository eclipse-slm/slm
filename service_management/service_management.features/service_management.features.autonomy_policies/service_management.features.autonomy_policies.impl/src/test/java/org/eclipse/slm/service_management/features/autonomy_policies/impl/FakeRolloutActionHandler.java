package org.eclipse.slm.service_management.features.autonomy_policies.impl;

import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequest;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestAction;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestCreateRequest;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ChangeRequestActionHandler;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ExecutionResult;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ResolvedTarget;
import org.springframework.security.core.Authentication;

import java.util.Optional;

/** Action handler of ROLLOUT and FIRMWARE_UPDATE for the tests: says what the change does per target. */
class FakeRolloutActionHandler implements ChangeRequestActionHandler {

    PerTargetChanges perTargetChanges;

    @Override
    public boolean supports(ChangeRequestAction action) {
        return action == ChangeRequestAction.ROLLOUT || action == ChangeRequestAction.FIRMWARE_UPDATE;
    }

    @Override
    public ResolvedTarget resolve(ChangeRequestCreateRequest request, Authentication requester) {
        throw new UnsupportedOperationException();
    }

    @Override
    public String contentHash(ChangeRequest changeRequest) {
        return "hash";
    }

    @Override
    public ExecutionResult execute(ChangeRequest changeRequest, Authentication executor) {
        throw new UnsupportedOperationException();
    }

    @Override
    public Optional<PerTargetChanges> perTargetChanges(ChangeRequest changeRequest) {
        return Optional.ofNullable(perTargetChanges);
    }
}
