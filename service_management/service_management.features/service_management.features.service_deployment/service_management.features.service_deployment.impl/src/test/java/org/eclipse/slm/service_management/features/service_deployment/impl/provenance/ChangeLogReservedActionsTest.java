package org.eclipse.slm.service_management.features.service_deployment.impl.provenance;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class ChangeLogReservedActionsTest {

    @ParameterizedTest
    @ValueSource(strings = { "DEPLOY", "deploy", " Update ", "VERIFICATION", "ACCESS_CHANGED", "log-pruned", "LOG PRUNED",
            "log.pruned", "\uFF24EPLOY", "DEP\u200BLOY", "DEPLOY\u00A0", "\tDEPLOY\n" })
    void spellingsOfReservedActionsAreReserved(String action) {
        assertThat(ChangeLogReservedActions.isReserved(action)).isTrue();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = { "", " ", "LOCAL_ROLLBACK", "DEPLOYED", "DE-PLOY", "ESCALATED" })
    void otherActionsAreNot(String action) {
        assertThat(ChangeLogReservedActions.isReserved(action)).isFalse();
    }
}
