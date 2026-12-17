package org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.dependencies;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class VersionRangeTest {

    @ParameterizedTest
    @CsvSource({
            "1.0.0, 1.0.0, 0",
            "1.2, 1.2.0, 0",
            "v1.2.0, 1.2.0, 0",
            "1.10.0, 1.9.0, 1",
            "2.0.0, 10.0.0, -1",
            "1.0.0-rc.1, 1.0.0, -1",
            "1.0.0-rc.2, 1.0.0-rc.10, -1",
            "1.0.0-alpha, 1.0.0-alpha.1, -1",
            "1.0.0-alpha.1, 1.0.0-beta, -1",
            "1.0.0+build.5, 1.0.0, 0",
            "1.0.0-snapshot.2, 1.0.0-snapshot.1, 1",
    })
    void comparesVersionsSemverLike(String a, String b, int expected) {
        assertThat(Integer.signum(VersionRange.compareVersions(a, b))).isEqualTo(expected);
        assertThat(Integer.signum(VersionRange.compareVersions(b, a))).isEqualTo(-expected);
    }

    @ParameterizedTest
    @CsvSource({
            "'>=1.2.0 <2.0.0', 1.2.0, true",
            "'>=1.2.0 <2.0.0', 1.9.9, true",
            "'>=1.2.0 <2.0.0', 2.0.0, false",
            "'>=1.2.0 <2.0.0', 1.1.9, false",
            "'>= 1.2.0', 1.3, true",
            "'>1.2.0', 1.2.0, false",
            "'<=1.2.0', 1.2.0, true",
            "'<1.2.0', 1.2.0-rc.1, true",
            "'=1.2.0', 1.2.0, true",
            "'1.2.0', 1.2.1, false",
            "'<1.0 || >=3.0', 3.1.0, true",
            "'<1.0 || >=3.0', 2.0.0, false",
            "'*', anything, true",
            "'', 0.0.1, true",
    })
    void matchesRanges(String range, String version, boolean expected) {
        assertThat(VersionRange.parse(range).matches(version)).isEqualTo(expected);
    }

    @ParameterizedTest
    @ValueSource(strings = {">=", ">=1.0 ||", "=>1.0", ">=*", "1.0 <", "~1.0"})
    void rejectsInvalidRanges(String range) {
        assertThatThrownBy(() -> VersionRange.parse(range)).isInstanceOf(IllegalArgumentException.class);
        assertThat(VersionRange.isValid(range)).isFalse();
    }

    @Test
    void emptyVersionDoesNotMatchARealRange() {
        assertThat(VersionRange.parse(">=1.0").matches("")).isFalse();
        assertThat(VersionRange.parse(">=1.0").matches(null)).isFalse();
    }
}
