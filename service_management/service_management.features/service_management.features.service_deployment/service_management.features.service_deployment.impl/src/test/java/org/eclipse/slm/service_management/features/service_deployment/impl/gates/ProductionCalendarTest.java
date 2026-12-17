package org.eclipse.slm.service_management.features.service_deployment.impl.gates;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProductionCalendarTest {

    private static final ZoneId UTC = ZoneId.of("UTC");
    private static final Duration HORIZON = Duration.ofDays(14);

    /** Morning shift Mon-Fri 06-14 UTC with maintenance 12:00-13:00 on each occurrence (IDTA 02067 style). */
    private static final String SHIFTS = """
            BEGIN:VCALENDAR
            VERSION:2.0
            PRODID:-//test//Production Calendar//EN
            BEGIN:VEVENT
            UID:morning@test
            DTSTAMP:20261201T080000Z
            DTSTART:20261207T060000Z
            DTEND:20261207T140000Z
            RRULE:FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR
            X-PRODUCTION-DAY:0
            X-BREAK:20261207T100000Z/PT30M
            X-MAINTENANCE:20261207T120000Z/PT1H
            END:VEVENT
            END:VCALENDAR
            """;

    private static ProductionCalendar calendar(String ics) {
        return ProductionCalendar.parse(ics, UTC);
    }

    @Test
    void maintenancePeriodRecursWithItsEvent() {
        // Thursday 17.12.2026 12:30 UTC: inside the recurring maintenance period
        var state = calendar(SHIFTS).stateAt(Instant.parse("2026-12-17T12:30:00Z"), List.of("X-MAINTENANCE"),
                false, Duration.ZERO, HORIZON);
        assertThat(state.open()).isTrue();
        assertThat(state.openUntil()).isEqualTo(Instant.parse("2026-12-17T13:00:00Z"));
    }

    @Test
    void closedDuringProductionGivesNextWindow() {
        var state = calendar(SHIFTS).stateAt(Instant.parse("2026-12-17T08:00:00Z"), List.of("X-MAINTENANCE"),
                false, Duration.ZERO, HORIZON);
        assertThat(state.open()).isFalse();
        assertThat(state.nextStart()).isEqualTo(Instant.parse("2026-12-17T12:00:00Z"));
    }

    @Test
    void minRemainingSkipsAWindowThatEndsTooSoon() {
        var state = calendar(SHIFTS).stateAt(Instant.parse("2026-12-17T12:45:00Z"), List.of("X-MAINTENANCE"),
                false, Duration.ofMinutes(30), HORIZON);
        assertThat(state.open()).isFalse();
        // Friday's maintenance
        assertThat(state.nextStart()).isEqualTo(Instant.parse("2026-12-18T12:00:00Z"));
    }

    @Test
    void nonProductionTimeIsWindowOutsideShifts() {
        var cal = calendar(SHIFTS);
        var evening = cal.stateAt(Instant.parse("2026-12-17T18:00:00Z"), List.of(), true, Duration.ZERO, HORIZON);
        assertThat(evening.open()).isTrue();
        assertThat(evening.openUntil()).isEqualTo(Instant.parse("2026-12-18T06:00:00Z"));
        // Weekend: open from Friday 14:00 until Monday 06:00
        var saturday = cal.stateAt(Instant.parse("2026-12-19T10:00:00Z"), List.of(), true, Duration.ZERO, HORIZON);
        assertThat(saturday.openUntil()).isEqualTo(Instant.parse("2026-12-21T06:00:00Z"));
        var shift = cal.stateAt(Instant.parse("2026-12-17T08:00:00Z"), List.of(), true, Duration.ZERO, HORIZON);
        assertThat(shift.open()).isFalse();
        assertThat(shift.nextStart()).isEqualTo(Instant.parse("2026-12-17T14:00:00Z"));
    }

    @Test
    void nonProductionAndMaintenanceAreMerged() {
        var state = calendar(SHIFTS).stateAt(Instant.parse("2026-12-17T08:00:00Z"), List.of("X-MAINTENANCE", "X-BREAK"),
                true, Duration.ZERO, HORIZON);
        assertThat(state.nextStart()).isEqualTo(Instant.parse("2026-12-17T10:00:00Z"));
    }

    @Test
    void customWindowVariableAndDashSeparatedPeriods() {
        var ics = """
                BEGIN:VCALENDAR
                VERSION:2.0
                PRODID:-//test//EN
                BEGIN:VEVENT
                UID:change@test
                DTSTAMP:20261201T080000Z
                DTSTART:20261218T060000Z
                DTEND:20261218T080000Z
                X-CHANGE-WINDOW:20261218T060000Z-20261218T070000Z,20261218T073000Z/20261218T080000Z
                END:VEVENT
                END:VCALENDAR
                """;
        var cal = calendar(ics);
        var windows = cal.windows(List.of("X-CHANGE-WINDOW"), false, Instant.parse("2026-12-18T00:00:00Z"),
                Instant.parse("2026-12-19T00:00:00Z"));
        assertThat(windows).containsExactly(
                new ProductionCalendar.Interval(Instant.parse("2026-12-18T06:00:00Z"), Instant.parse("2026-12-18T07:00:00Z")),
                new ProductionCalendar.Interval(Instant.parse("2026-12-18T07:30:00Z"), Instant.parse("2026-12-18T08:00:00Z")));
        // X-MAINTENANCE is not set: no window
        assertThat(cal.windows(List.of("X-MAINTENANCE"), false, Instant.parse("2026-12-18T00:00:00Z"),
                Instant.parse("2026-12-19T00:00:00Z"))).isEmpty();
    }

    @Test
    void timeZoneOfTheEventIsUsed() {
        var ics = """
                BEGIN:VCALENDAR
                VERSION:2.0
                PRODID:-//test//EN
                BEGIN:VEVENT
                UID:tz@test
                DTSTAMP:20261201T080000Z
                DTSTART;TZID=Europe/Berlin:20261217T220000
                DTEND;TZID=Europe/Berlin:20261217T230000
                X-MAINTENANCE:20261217T210000Z/PT1H
                END:VEVENT
                END:VCALENDAR
                """;
        // 22:00 Berlin = 21:00 UTC; the event and its maintenance period coincide
        var state = calendar(ics).stateAt(Instant.parse("2026-12-17T21:30:00Z"), List.of(), true, Duration.ZERO, HORIZON);
        assertThat(state.open()).isFalse();
        assertThat(state.nextStart()).isEqualTo(Instant.parse("2026-12-17T22:00:00Z"));
    }

    @Test
    void lastUpdateIsTheNewestStamp() {
        assertThat(calendar(SHIFTS).lastUpdate()).contains(Instant.parse("2026-12-01T08:00:00Z"));
    }

    @Test
    void invalidCalendarIsRejected() {
        assertThatThrownBy(() -> ProductionCalendar.parse("not a calendar", UTC))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void durationsInWeeksAndSigned() {
        assertThat(ProductionCalendar.parseDuration("P1W")).contains(Duration.ofDays(7));
        assertThat(ProductionCalendar.parseDuration("PT90M")).contains(Duration.ofMinutes(90));
        assertThat(ProductionCalendar.parseDuration("-PT1H")).contains(Duration.ofHours(-1));
        assertThat(ProductionCalendar.parseDuration("bogus")).isEmpty();
    }
}
