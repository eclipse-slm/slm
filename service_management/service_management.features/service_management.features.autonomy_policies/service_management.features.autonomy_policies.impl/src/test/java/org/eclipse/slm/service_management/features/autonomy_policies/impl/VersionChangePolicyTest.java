package org.eclipse.slm.service_management.features.autonomy_policies.impl;

import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyDecision;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyEvaluation;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyLevel;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicy;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicySpec;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicySpec.AllowedChange;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicySpec.Envelope;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicySpec.Scope;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicyStatus;
import org.eclipse.slm.service_management.features.autonomy_policies.api.ChangeProposal;
import org.eclipse.slm.service_management.features.autonomy_policies.api.exceptions.AutonomyPolicyInvalidException;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Which version changes a policy can approve: only to versions it lists by id. */
class VersionChangePolicyTest {

    private static final Instant NOW = Instant.parse("2026-12-25T10:00:00Z");
    private static final UUID FROM = UUID.randomUUID();
    private static final UUID TO = UUID.randomUUID();

    private static AutonomyPolicySpec spec(AllowedChange version) {
        return new AutonomyPolicySpec("Updates", null, new Scope(List.of(TestPolicies.RESOURCE), List.of()),
                new Envelope(1, List.of("UPDATE"), List.of(version), null, List.of(), null), null);
    }

    private static AutonomyEvaluation evaluate(AllowedChange version) {
        var policy = new AutonomyPolicy(UUID.randomUUID(), 1, AutonomyPolicyStatus.APPROVED, "hash", "a", NOW, "b",
                NOW, spec(version));
        var proposal = new ChangeProposal(UUID.randomUUID(), "UPDATE", TestPolicies.RESOURCE, null, 1,
                List.of(new ChangeProposal.Change("version", FROM.toString(), TO.toString(), "SLM")), List.of());
        return AutonomyPolicyEvaluator.evaluate(proposal, policy, AutonomyLevel.ENVELOPE,
                new FakeChangeRequestHistory(), NOW);
    }

    @Test
    void versionWithoutAllowedValuesIsNotAValidPolicy() {
        for (var values : java.util.Arrays.asList(null, List.<String>of())) {
            assertThatThrownBy(() -> PolicySpecValidator.validate(
                    spec(new AllowedChange("version", null, null, null, values))))
                    .isInstanceOf(AutonomyPolicyInvalidException.class).hasMessageContaining("without restriction");
        }
    }

    @Test
    void numericLimitsNeverApproveAVersion() {
        var numeric = new AllowedChange("version", 0.0, 1e40, null, null);
        PolicySpecValidator.validate(spec(numeric));
        assertThat(evaluate(numeric).decision()).isEqualTo(AutonomyDecision.REQUIRE_HUMAN);
    }

    /** The validator keeps such a policy out, the evaluator does not rely on it. */
    @Test
    void ruleWithoutLimitApprovesNothing() {
        assertThat(evaluate(new AllowedChange("version", null, null, null, null)).decision())
                .isEqualTo(AutonomyDecision.REQUIRE_HUMAN);
    }

    /** The evaluator compares the id; the content is checked by the service, see AutonomyPolicyServiceIT. */
    @Test
    void listedVersionIsAllowed() {
        assertThat(evaluate(new AllowedChange("version", null, null, null, List.of(TO.toString()))).decision())
                .isEqualTo(AutonomyDecision.AUTO_APPROVE);
    }
}
