package org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PostDeploymentCheckRuleTest {

    @Test
    void defaultsAreValid() {
        var rule = new PostDeploymentCheckRule(Map.of(), 10, 30);
        assertThat(rule.getWindowMinutes()).isEqualTo(10);
    }

    @Test
    void intervalMustBePositive() {
        assertThatThrownBy(() -> new PostDeploymentCheckRule(Map.of(), 10, 0))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("intervalSeconds");
        assertThatThrownBy(() -> new PostDeploymentCheckRule(Map.of(), 10, -5))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void windowIsLimited() {
        assertThatThrownBy(() -> new PostDeploymentCheckRule(Map.of(), 0, 30))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("windowMinutes");
        assertThatThrownBy(() -> new PostDeploymentCheckRule(Map.of(), 1441, 30))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(new PostDeploymentCheckRule(Map.of(), 1440, 3600).getWindowMinutes()).isEqualTo(1440);
    }
}
