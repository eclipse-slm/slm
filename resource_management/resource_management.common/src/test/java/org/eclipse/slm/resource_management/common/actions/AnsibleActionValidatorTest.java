package org.eclipse.slm.resource_management.common.actions;

import org.eclipse.slm.resource_management.common.exceptions.InvalidActionDefinitionException;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AnsibleActionValidatorTest {

    private static void validate(java.util.Collection<?> connectionTypes, Integer timeout) {
        AnsibleActionValidator.validate("INSTALL action", "https://git/repo.git", "main", "install.yml",
                connectionTypes, timeout);
    }

    @Test
    void acceptsValidDefinition() {
        assertThatCode(() -> validate(Set.of("ssh"), 240)).doesNotThrowAnyException();
        assertThatCode(() -> validate(Set.of("ssh"), null)).doesNotThrowAnyException();
    }

    @Test
    void rejectsMissingOrEmptyConnectionTypes() {
        assertThatThrownBy(() -> validate(null, 10)).isInstanceOf(InvalidActionDefinitionException.class)
                .hasMessageContaining("connectionTypes");
        assertThatThrownBy(() -> validate(List.of(), 10)).isInstanceOf(InvalidActionDefinitionException.class)
                .hasMessageContaining("connectionTypes");
    }

    @Test
    void rejectsTimeoutAboveServiceMaximum() {
        assertThatThrownBy(() -> validate(Set.of("ssh"), 241)).isInstanceOf(InvalidActionDefinitionException.class)
                .hasMessageContaining("timeoutMinutes");
        assertThatThrownBy(() -> validate(Set.of("ssh"), 0)).isInstanceOf(InvalidActionDefinitionException.class);
    }
}
