package org.eclipse.slm.service_management.features.autonomy_policies.impl;

import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicySpec;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.eclipse.slm.service_management.features.autonomy_policies.impl.TestPolicies.RESOURCE;
import static org.eclipse.slm.service_management.features.autonomy_policies.impl.TestPolicies.spec;

class PolicyJsonTest {

    @Test
    void canonicalJsonIsSortedCompactAndWithoutNulls() {
        var minimal = new AutonomyPolicySpec("Ä", null,
                new AutonomyPolicySpec.Scope(List.of(RESOURCE), null),
                new AutonomyPolicySpec.Envelope(1, null, List.of(new AutonomyPolicySpec.AllowedChange("t", 2.0, 7.5, null, null)),
                        null, null, null),
                null);
        var json = PolicyJson.toCanonicalJson(minimal);
        assertThat(json).isEqualTo("{\"envelope\":{\"allowedChanges\":[{\"key\":\"t\",\"max\":7.5,\"min\":2.0}],"
                + "\"maxRiskClass\":1,\"requiredEvidence\":[]},\"name\":\"Ä\","
                + "\"scope\":{\"resourceIds\":[\"11111111-1111-1111-1111-111111111111\"],\"serviceInstanceIds\":[]}}");
        // Test vector for other implementations (e.g. a local guard), computed with
        // python3 -c 'import json,hashlib;print(hashlib.sha256(json.dumps(json.loads(s),sort_keys=True,
        //   separators=(",",":"),ensure_ascii=False).encode()).hexdigest())'
        assertThat(PolicyJson.sha256(json)).isEqualTo(PYTHON_HASH);
    }

    /** Second test vector (hash computed with Python as above): scope by offering, rollouts with maxTargets. */
    @Test
    void maxTargetsAndOfferingScopeInTheCanonicalJson() {
        var json = PolicyJson.toCanonicalJson(new AutonomyPolicySpec("Fleet update", null,
                new AutonomyPolicySpec.Scope(null, null, List.of(RESOURCE)),
                new AutonomyPolicySpec.Envelope(1, List.of("UPDATE", "ROLLOUT"),
                        List.of(new AutonomyPolicySpec.AllowedChange("version", null, null, null,
                                List.of("22222222-2222-2222-2222-222222222222"))), null, null, null, 3),
                null));
        assertThat(json).contains("\"maxTargets\":3").contains("\"serviceOfferingIds\":[");
        assertThat(PolicyJson.sha256(json)).as(json).isEqualTo("b9564e494ab167e0422114bdfd83082e10fa7f938a3ed34c306e58aa911e2afd");
    }

    @Test
    void roundTripKeepsHash() {
        var json = PolicyJson.toCanonicalJson(spec(RESOURCE));
        var again = PolicyJson.toCanonicalJson(PolicyJson.fromJson(json));
        assertThat(again).isEqualTo(json);
    }

    static final String PYTHON_HASH = "6798b36696023690532edb23d5622a218017e564619a55900ee706dea47bce5a";

    @Test
    void strictReadingRejectsUnknownFields() {
        var mapper = tools.jackson.databind.json.JsonMapper.shared();
        var json = mapper.readTree(PolicyJson.toCanonicalJson(spec(RESOURCE)));
        assertThat(PolicyJson.fromJsonStrict(json)).isEqualTo(spec(RESOURCE));
        ((tools.jackson.databind.node.ObjectNode) json.get("envelope")).put("executionGate", "x");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> PolicyJson.fromJsonStrict(json))
                .isInstanceOf(org.eclipse.slm.service_management.features.autonomy_policies.api.exceptions.AutonomyPolicyInvalidException.class)
                .hasMessageContaining("executionGate");
    }
}
