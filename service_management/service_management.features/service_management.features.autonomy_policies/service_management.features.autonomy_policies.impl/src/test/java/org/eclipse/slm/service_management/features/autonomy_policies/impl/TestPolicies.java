package org.eclipse.slm.service_management.features.autonomy_policies.impl;

import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicySpec;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicySpec.AllowedChange;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicySpec.Envelope;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicySpec.RateLimit;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicySpec.RequiredEvidence;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicySpec.Review;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicySpec.Scope;
import org.eclipse.slm.service_management.features.autonomy_policies.api.ChangeProposal;
import org.eclipse.slm.service_management.features.autonomy_policies.api.OverdueReviewAction;

import java.util.List;
import java.util.UUID;

final class TestPolicies {

    static final UUID RESOURCE = UUID.fromString("11111111-1111-1111-1111-111111111111");
    static final UUID OTHER_RESOURCE = UUID.fromString("22222222-2222-2222-2222-222222222222");

    private TestPolicies() {
    }

    static AutonomyPolicySpec spec(UUID... resources) {
        return new AutonomyPolicySpec("Parameter tuning", "Timeouts may be tuned autonomously",
                new Scope(List.of(resources), List.of()),
                new Envelope(1, null,
                        List.of(new AllowedChange("timeout_s", 2.0, 10.0, 2.0, null),
                                new AllowedChange("mode", null, null, null, List.of("normal", "slow"))),
                        new RateLimit(2, "PT8H"),
                        List.of(new RequiredEvidence("TWIN_TEST", "PASSED", null)),
                        null, null),
                new Envelope(2, null, List.of(new AllowedChange("timeout_s", 1.0, 20.0, null, null)),
                        null, List.of(), true, null),
                new Review("PT4H", OverdueReviewAction.LOWER_TO_PROPOSE_ONLY, List.of("user-1")));
    }

    static ChangeProposal proposal(String oldValue, String newValue) {
        return new ChangeProposal(UUID.randomUUID(), null, RESOURCE, null, 1,
                List.of(new ChangeProposal.Change("timeout_s", oldValue, newValue, "SLM")),
                List.of(new ChangeProposal.Evidence("twin_test", "passed", "job-1", null, "SLM")));
    }
}
