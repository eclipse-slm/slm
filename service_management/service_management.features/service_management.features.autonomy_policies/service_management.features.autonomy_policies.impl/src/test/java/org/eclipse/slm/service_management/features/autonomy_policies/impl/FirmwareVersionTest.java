package org.eclipse.slm.service_management.features.autonomy_policies.impl;

import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicySpec.VersionJump;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

class FirmwareVersionTest {

    @ParameterizedTest
    @CsvSource({
            "1.2.3, 1.2.4, PATCH",
            "1.2.9, 1.2.10, PATCH",
            "v1.2, 1.2.1, PATCH",
            "1.2.3-rc.1, 1.2.3, PATCH",
            "1.2.3, 1.3.0, MINOR",
            "1.2.3, 1.4.1+build.5, MINOR",
            "1.2.3, 2.0.0, MAJOR",
            "7, 8, MAJOR"
    })
    void updateIsWithinItsJumpAndLargerOnesOnly(String from, String to, VersionJump jump) {
        for (var max : VersionJump.values()) {
            var violation = FirmwareVersion.violation(from, to, max);
            if (max.compareTo(jump) >= 0) {
                assertThat(violation).as("max %s", max).isEmpty();
            } else {
                assertThat(violation).get().asString().contains(jump + " jump").contains("at most " + max);
            }
        }
    }

    @ParameterizedTest
    @CsvSource(nullValues = "null", value = {
            "null, 1.2.4, is unknown",
            "' ', 1.2.4, is unknown",
            "1.2.3, null, is unknown",
            "1.2.3.4, 1.2.4, cannot be compared",
            "1.2.3, release-5, cannot be compared",
            "1.2.3, 1.2.3, not an update",
            "1.2.3+a, 1.2.3+b, not an update",
            "1.2.3, 1.2.2, not an update",
            "1.2.3, 1.1.9, not an update",
            "2.0.0, 1.9.9, not an update",
            "1.2.3, 1.2.4-rc.1, pre-release",
            "1.2.4-rc.1, 1.2.4-rc.2, pre-release"
    })
    void inDoubtAPersonDecides(String from, String to, String reason) {
        assertThat(FirmwareVersion.violation(from, to, VersionJump.MAJOR)).get().asString().contains(reason);
    }

    @Test
    void withoutLimitNothingIsAllowed() {
        assertThat(FirmwareVersion.violation("1.2.3", "1.2.4", null)).isPresent();
    }
}
