package org.eclipse.slm.service_management.features.autonomy_policies.impl;

import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicySpec;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicySpec.Scope;
import org.eclipse.slm.service_management.features.autonomy_policies.api.exceptions.AutonomyPolicyInvalidException;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.eclipse.slm.service_management.features.autonomy_policies.impl.TestPolicies.RESOURCE;
import static org.eclipse.slm.service_management.features.autonomy_policies.impl.TestPolicies.spec;

/** Scope by service offering: coverage, overlaps, validation and content hash compatibility. */
class ScopeTest {

    private static final UUID INSTANCE = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final UUID OFFERING = UUID.fromString("44444444-4444-4444-4444-444444444444");
    private static final UUID OTHER_OFFERING = UUID.fromString("55555555-5555-5555-5555-555555555555");

    @Test
    void offeringScopeCoversTargetsOfThatOfferingOnly() {
        var scope = new Scope(List.of(), List.of(), List.of(OFFERING));

        assertThat(scope.covers(null, null, OFFERING)).isTrue();
        assertThat(scope.covers(RESOURCE, INSTANCE, OFFERING)).isTrue();
        assertThat(scope.covers(RESOURCE, INSTANCE, OTHER_OFFERING)).isFalse();
        assertThat(scope.covers(RESOURCE, INSTANCE)).isFalse();
        assertThat(scope.covers(null, null, null)).isFalse();
    }

    @Test
    void anyListedIdOfTheTargetCovers() {
        assertThat(new Scope(List.of(RESOURCE), null, null).covers(RESOURCE, INSTANCE, OFFERING)).isTrue();
        assertThat(new Scope(null, List.of(INSTANCE), null).covers(RESOURCE, INSTANCE, OFFERING)).isTrue();
        assertThat(new Scope(null, List.of(INSTANCE), null).covers(null, UUID.randomUUID(), OFFERING)).isFalse();
    }

    @Test
    void scopesOverlapOnTheSameOffering() {
        var offering = new Scope(null, null, List.of(OFFERING));
        assertThat(offering.overlaps(new Scope(null, null, List.of(OTHER_OFFERING, OFFERING)))).isTrue();
        assertThat(offering.overlaps(new Scope(null, null, List.of(OTHER_OFFERING)))).isFalse();
        // different kinds are not compared on approval (depends on the deployments), see the runtime rule
        assertThat(offering.overlaps(new Scope(List.of(RESOURCE), List.of(INSTANCE), null))).isFalse();
    }

    @Test
    void scopeWithOnlyAnOfferingIsValidAnEmptyScopeIsNot() {
        assertThatCode(() -> PolicySpecValidator.validate(withScope(new Scope(null, null, List.of(OFFERING)))))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> PolicySpecValidator.validate(withScope(new Scope(null, null, List.of()))))
                .isInstanceOf(AutonomyPolicyInvalidException.class)
                .hasMessageContaining("service offering");
    }

    @Test
    void absentOrEmptyOfferingIdsKeepTheCanonicalJsonAndHash() {
        var withoutField = PolicyJson.toCanonicalJson(withScope(new Scope(List.of(RESOURCE), null)));
        var withNull = PolicyJson.toCanonicalJson(withScope(new Scope(List.of(RESOURCE), null, null)));
        var withEmpty = PolicyJson.toCanonicalJson(withScope(new Scope(List.of(RESOURCE), null, List.of())));

        assertThat(withNull).isEqualTo(withoutField).doesNotContain("serviceOfferingIds");
        assertThat(withEmpty).isEqualTo(withoutField);
        // the canonical JSON and hash of the existing test vector stay as they were
        var minimal = new AutonomyPolicySpec("Ä", null, new Scope(List.of(RESOURCE), null, List.of()),
                new AutonomyPolicySpec.Envelope(1, null,
                        List.of(new AutonomyPolicySpec.AllowedChange("t", 2.0, 7.5, null, null)), null, null, null),
                null);
        assertThat(PolicyJson.sha256(PolicyJson.toCanonicalJson(minimal))).isEqualTo(PolicyJsonTest.PYTHON_HASH);
    }

    @Test
    void storedPolicyWithoutTheFieldKeepsItsHashAfterReading() {
        var stored = "{\"envelope\":{\"allowedChanges\":[{\"key\":\"t\",\"max\":7.5,\"min\":2.0}],"
                + "\"maxRiskClass\":1,\"requiredEvidence\":[]},\"name\":\"Ä\","
                + "\"scope\":{\"resourceIds\":[\"11111111-1111-1111-1111-111111111111\"],\"serviceInstanceIds\":[]}}";
        var read = PolicyJson.fromJson(stored);

        assertThat(read.scope().serviceOfferingIds()).isEmpty();
        assertThat(PolicyJson.toCanonicalJson(read)).isEqualTo(stored);
    }

    @Test
    void offeringIdsArePartOfTheCanonicalJsonAndHash() {
        var json = PolicyJson.toCanonicalJson(withScope(new Scope(null, null, List.of(OFFERING))));
        assertThat(json).contains("\"scope\":{\"resourceIds\":[],\"serviceInstanceIds\":[],"
                + "\"serviceOfferingIds\":[\"44444444-4444-4444-4444-444444444444\"]}");
        assertThat(PolicyJson.sha256(json))
                .isNotEqualTo(PolicyJson.sha256(PolicyJson.toCanonicalJson(withScope(new Scope(null, null,
                        List.of(OTHER_OFFERING))))));
        assertThat(PolicyJson.toCanonicalJson(PolicyJson.fromJson(json))).isEqualTo(json);
    }

    @Test
    void apiJsonOmitsEmptyOfferingIdsSoConsumersComputeTheSameHash() {
        // the REST API serializes with its default mapper; a consumer hashes the spec it receives
        var mapper = tools.jackson.databind.json.JsonMapper.shared();
        var spec = withScope(new Scope(List.of(RESOURCE), null));
        assertThat(mapper.writeValueAsString(spec)).doesNotContain("serviceOfferingIds");
        assertThat(PolicyJson.toCanonicalJson(mapper.readValue(mapper.writeValueAsString(spec), AutonomyPolicySpec.class)))
                .isEqualTo(PolicyJson.toCanonicalJson(spec));
    }

    @Test
    void strictReadingAcceptsOfferingIds() {
        var mapper = tools.jackson.databind.json.JsonMapper.shared();
        var spec = withScope(new Scope(null, null, List.of(OFFERING)));
        assertThat(PolicyJson.fromJsonStrict(mapper.readTree(PolicyJson.toCanonicalJson(spec)))).isEqualTo(spec);
    }

    static AutonomyPolicySpec withScope(Scope scope) {
        var base = spec(RESOURCE);
        return new AutonomyPolicySpec(base.name(), base.description(), scope, base.envelope(), base.review());
    }
}
