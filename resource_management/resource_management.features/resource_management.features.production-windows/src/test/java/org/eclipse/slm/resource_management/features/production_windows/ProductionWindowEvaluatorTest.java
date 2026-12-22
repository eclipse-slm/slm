package org.eclipse.slm.resource_management.features.production_windows;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ProductionWindowEvaluatorTest {

    // Wednesday 2026-12-16 10:00 UTC
    private static final Instant NOW = Instant.parse("2026-12-16T10:00:00Z");
    private static final String SM = "urn:example:operating-state";

    private WindowSource source;
    private ProductionWindowEvaluator evaluator;
    private final UUID resourceId = UUID.randomUUID();
    private ProductionWindowProfile profile;

    @BeforeEach
    void setUp() {
        source = mock(WindowSource.class);
        evaluator = new ProductionWindowEvaluator(source, Clock.fixed(NOW, ZoneOffset.UTC), ZoneId.of("UTC"), Duration.ofDays(31));
        profile = new ProductionWindowProfile(UUID.randomUUID());
    }

    private static String calendar(String maintenance, String dtstamp) {
        return """
                BEGIN:VCALENDAR
                VERSION:2.0
                PRODID:-//test//EN
                BEGIN:VEVENT
                UID:maint
                DTSTAMP:%s
                DTSTART:20261216T000000Z
                DTEND:20261217T000000Z
                SUMMARY:Maintenance
                X-MAINTENANCE:%s
                END:VEVENT
                END:VCALENDAR
                """.formatted(dtstamp, maintenance);
    }

    private void calendarIs(String ics) {
        when(source.readCalendar(resourceId, profile.getCalendarSemanticId()))
                .thenReturn(Optional.of(new WindowSource.CalendarDocument(ics, "sm-1")));
    }

    @Test
    void openInsideMaintenance() {
        calendarIs(calendar("20261216T093000Z/20261216T113000Z", "20261216T090000Z"));
        var result = evaluator.evaluate(resourceId, profile);
        assertThat(result.open()).isTrue();
        assertThat(result.openUntil()).isEqualTo(Instant.parse("2026-12-16T11:30:00Z"));
    }

    @Test
    void closedOutsideMaintenanceWithNextStart() {
        calendarIs(calendar("20261216T140000Z/20261216T150000Z", "20261216T090000Z"));
        var result = evaluator.evaluate(resourceId, profile);
        assertThat(result.open()).isFalse();
        assertThat(result.nextWindowStart()).isEqualTo(Instant.parse("2026-12-16T14:00:00Z"));
    }

    @Test
    void closedWithoutCalendar() {
        when(source.readCalendar(any(), any())).thenReturn(Optional.empty());
        assertThat(evaluator.evaluate(resourceId, profile).open()).isFalse();
    }

    @Test
    void closedWhenCalendarIsStale() {
        profile.setMaxCalendarAgeMinutes(30);
        calendarIs(calendar("20261216T093000Z/20261216T113000Z", "20261216T080000Z"));
        var result = evaluator.evaluate(resourceId, profile);
        assertThat(result.open()).isFalse();
        assertThat(result.detail()).contains("older than 30 minutes");
    }

    @Test
    void emptyCalendarIsNotReportedAsStale() {
        profile.setMaxCalendarAgeMinutes(30);
        calendarIs("""
                BEGIN:VCALENDAR
                VERSION:2.0
                PRODID:-//test//EN
                END:VCALENDAR
                """);
        var result = evaluator.evaluate(resourceId, profile);
        assertThat(result.open()).isFalse();
        assertThat(result.detail()).contains("has no events").doesNotContain("older than");
    }

    @Test
    void closedWhenSourceFails() {
        when(source.readCalendar(any(), any())).thenThrow(new WindowSource.WindowSourceException("registry down"));
        assertThat(evaluator.evaluate(resourceId, profile).open()).isFalse();
        reset(source);
        when(source.readCalendar(any(), any())).thenThrow(new IllegalStateException("boom"));
        var result = evaluator.evaluate(resourceId, profile);
        assertThat(result.open()).isFalse();
        assertThat(result.detail()).contains("IllegalStateException");
    }

    @Test
    void closedWhenCalendarIsInvalid() {
        calendarIs("not a calendar");
        assertThat(evaluator.evaluate(resourceId, profile).open()).isFalse();
    }

    private WindowCondition condition(WindowConditionOperator op, List<String> values, String tsPath, Integer maxAge) {
        return new WindowCondition(SM, "State", op, values, tsPath, maxAge, "machine state");
    }

    private void conditionsOnly(WindowCondition... conditions) {
        profile.setWindowVariables(List.of());
        profile.setConditions(List.of(conditions));
    }

    @Test
    void conditionMet() {
        conditionsOnly(condition(WindowConditionOperator.IN, List.of("IDLE", "STOPPED"), null, null));
        when(source.readValue(resourceId, SM, "State")).thenReturn(Optional.of("IDLE"));
        assertThat(evaluator.evaluate(resourceId, profile).open()).isTrue();
        verify(source, never()).readCalendar(any(), any());
    }

    @Test
    void conditionNotMetOrMissing() {
        conditionsOnly(condition(WindowConditionOperator.EQUALS, List.of("IDLE"), null, null));
        when(source.readValue(resourceId, SM, "State")).thenReturn(Optional.of("RUNNING"));
        assertThat(evaluator.evaluate(resourceId, profile).detail()).contains("not met");
        when(source.readValue(resourceId, SM, "State")).thenReturn(Optional.empty());
        assertThat(evaluator.evaluate(resourceId, profile).detail()).contains("no value");
    }

    @Test
    void conditionValueMustBeFresh() {
        conditionsOnly(condition(WindowConditionOperator.EQUALS, List.of("IDLE"), "Timestamp", 60));
        when(source.readValue(resourceId, SM, "State")).thenReturn(Optional.of("IDLE"));
        when(source.readValue(resourceId, SM, "Timestamp")).thenReturn(Optional.of("2026-12-16T09:59:30Z"));
        assertThat(evaluator.evaluate(resourceId, profile).open()).isTrue();
        when(source.readValue(resourceId, SM, "Timestamp")).thenReturn(Optional.of("2026-12-16T09:50:00Z"));
        assertThat(evaluator.evaluate(resourceId, profile).open()).isFalse();
        when(source.readValue(resourceId, SM, "Timestamp")).thenReturn(Optional.empty());
        assertThat(evaluator.evaluate(resourceId, profile).open()).isFalse();
    }

    @Test
    void calendarAndConditionsMustBothHold() {
        calendarIs(calendar("20261216T093000Z/20261216T113000Z", "20261216T090000Z"));
        profile.setConditions(List.of(condition(WindowConditionOperator.EQUALS, List.of("IDLE"), null, null)));
        when(source.readValue(resourceId, SM, "State")).thenReturn(Optional.of("RUNNING"));
        assertThat(evaluator.evaluate(resourceId, profile).open()).isFalse();
    }

    @Test
    void operators() {
        var lt = condition(WindowConditionOperator.LESS_THAN, List.of("10"), null, null);
        assertThat(ProductionWindowEvaluator.matches(WindowConditionOperator.LESS_THAN, "9.5", lt)).isTrue();
        assertThat(ProductionWindowEvaluator.matches(WindowConditionOperator.LESS_THAN, "10", lt)).isFalse();
        assertThat(ProductionWindowEvaluator.matches(WindowConditionOperator.LESS_THAN, "abc", lt)).isFalse();
        assertThat(ProductionWindowEvaluator.matches(WindowConditionOperator.GREATER_THAN, "abc", lt)).isFalse();
        assertThat(ProductionWindowEvaluator.matches(WindowConditionOperator.GREATER_THAN, "11", lt)).isTrue();
        var in = condition(WindowConditionOperator.NOT_IN, List.of("FAULT", "RUNNING"), null, null);
        assertThat(ProductionWindowEvaluator.matches(WindowConditionOperator.NOT_IN, "IDLE", in)).isTrue();
        assertThat(ProductionWindowEvaluator.matches(WindowConditionOperator.NOT_IN, "FAULT", in)).isFalse();
        assertThat(ProductionWindowEvaluator.matches(WindowConditionOperator.NOT_EQUALS, "RUNNING", in)).isTrue();
    }

    @Test
    void closedWhenCalendarIsDatedInTheFuture() {
        // a DTSTAMP in the future would otherwise count as fresh forever
        profile.setMaxCalendarAgeMinutes(30);
        calendarIs(calendar("20261216T093000Z/20261216T113000Z", "20271216T090000Z"));
        var result = evaluator.evaluate(resourceId, profile);
        assertThat(result.open()).isFalse();
        assertThat(result.detail()).contains("in the future");
    }

    @Test
    void nonProductionTimeIsClosedWithoutEvents() {
        profile.setWindowVariables(new java.util.ArrayList<>());
        profile.setNonProductionTime(true);
        calendarIs("""
                BEGIN:VCALENDAR
                VERSION:2.0
                PRODID:-//test//EN
                END:VCALENDAR
                """);
        var result = evaluator.evaluate(resourceId, profile);
        assertThat(result.open()).isFalse();
        assertThat(result.detail()).contains("has no events");
    }

    @Test
    void conditionWithTimestampInTheFutureIsNotMet() {
        conditionsOnly(condition(WindowConditionOperator.IN, List.of("IDLE"), "LastUpdate", 120));
        when(source.readValue(resourceId, SM, "State")).thenReturn(Optional.of("IDLE"));
        when(source.readValue(resourceId, SM, "LastUpdate")).thenReturn(Optional.of("2027-01-01T00:00:00Z"));
        var result = evaluator.evaluate(resourceId, profile);
        assertThat(result.open()).isFalse();
        assertThat(result.detail()).contains("in the future");
    }
}
