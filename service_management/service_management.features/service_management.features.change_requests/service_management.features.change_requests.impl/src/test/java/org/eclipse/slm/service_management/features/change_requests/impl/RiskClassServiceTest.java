package org.eclipse.slm.service_management.features.change_requests.impl;

import org.eclipse.slm.service_management.features.change_requests.api.ChangeControlSettings;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RiskClassServiceTest {

    private final RiskClassJpaRepository riskClasses = mock(RiskClassJpaRepository.class);
    private final ChangeRequestJpaRepository changeRequests = mock(ChangeRequestJpaRepository.class);
    private final ChangeControlService changeControl = mock(ChangeControlService.class);
    private final RiskClassService service = new RiskClassService(riskClasses);

    @BeforeEach
    void setUp() {
        when(changeControl.getSettings()).thenReturn(new ChangeControlSettings(true, true, 1, 72, 1));
        service.setUsages(changeRequests, changeControl);
    }

    @Test
    void defaultRiskClassCannotBeDeleted() {
        assertThatThrownBy(() -> service.delete(1)).isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("default");
        verify(riskClasses, never()).deleteById(anyInt());
    }

    @Test
    void riskClassOfOpenChangeRequestsCannotBeDeleted() {
        when(changeRequests.existsByRiskClassAndStateIn(eq(2), eq(RiskClassService.OPEN_STATES))).thenReturn(true);
        assertThatThrownBy(() -> service.delete(2)).isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("not finished");
        verify(riskClasses, never()).deleteById(anyInt());
    }

    @Test
    void unusedRiskClassIsDeleted() {
        service.delete(3);
        verify(riskClasses).deleteById(3);
    }
}
