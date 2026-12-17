package org.eclipse.slm.service_management.features.service_deployment.impl.gates;

import net.fortuna.ical4j.data.CalendarBuilder;
import net.fortuna.ical4j.model.Calendar;
import net.fortuna.ical4j.model.Component;
import net.fortuna.ical4j.model.Period;
import net.fortuna.ical4j.model.Property;
import net.fortuna.ical4j.model.component.VEvent;

import java.io.StringReader;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.Temporal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * A production calendar in the iCalendar format of IDTA 02067 "Production Calendar": production events (VEVENT,
 * usually shifts with RRULE) that carry period properties such as {@code X-BREAK} and {@code X-MAINTENANCE}
 * ({@code start/end} or {@code start/duration}, comma separated; the periods recur with their event, shifted by the
 * offset of the occurrence from DTSTART). Answers whether a window is open at a moment and when the next one starts.
 *
 * <p>A window is a period of one of the window variables, or (with {@code nonProductionTime}) a time that no event
 * covers; overlapping and adjacent windows are merged. Times without zone (floating) are read in {@code zone}.
 */
public final class ProductionCalendar {

    /** How far back occurrences are expanded, so that a long event that started earlier is still seen. */
    static final Duration LOOKBACK = Duration.ofDays(8);

    private static final Pattern BASIC_DATE_TIME = Pattern.compile("\\d{8}T\\d{6}Z?");
    private static final DateTimeFormatter BASIC_LOCAL = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss", Locale.ROOT);

    private final Calendar calendar;
    private final ZoneId zone;

    private ProductionCalendar(Calendar calendar, ZoneId zone) {
        this.calendar = calendar;
        this.zone = zone;
    }

    /**
     * @throws IllegalArgumentException if {@code ics} is no valid iCalendar
     */
    public static ProductionCalendar parse(String ics, ZoneId zone) {
        try {
            return new ProductionCalendar(new CalendarBuilder().build(new StringReader(ics)), zone);
        } catch (Exception e) {
            throw new IllegalArgumentException("Production calendar is no valid iCalendar: " + e.getMessage(), e);
        }
    }

    /** Newest DTSTAMP or LAST-MODIFIED of the events, i.e. when the writer last refreshed the calendar. */
    public Optional<Instant> lastUpdate() {
        Instant newest = null;
        for (var event : this.events()) {
            for (var name : List.of(Property.DTSTAMP, Property.LAST_MODIFIED)) {
                var value = event.getProperty(name).map(Property::getValue).flatMap(this::parseInstant);
                if (value.isPresent() && (newest == null || value.get().isAfter(newest))) {
                    newest = value.get();
                }
            }
        }
        return Optional.ofNullable(newest);
    }

    /**
     * The windows that overlap {@code [from, to)}, merged and sorted.
     *
     * @param windowVariables   period properties that count as window, e.g. {@code X-MAINTENANCE}
     * @param nonProductionTime whether time outside every event counts as window
     */
    public List<Interval> windows(Collection<String> windowVariables, boolean nonProductionTime, Instant from, Instant to) {
        var expandFrom = from.minus(LOOKBACK);
        var windows = new ArrayList<Interval>();
        var production = new ArrayList<Interval>();
        for (var event : this.events()) {
            var dtStart = this.startOf(event);
            if (dtStart.isEmpty()) {
                continue;
            }
            for (var occurrence : this.occurrences(event, expandFrom, to)) {
                production.add(occurrence);
                var offset = Duration.between(dtStart.get(), occurrence.start());
                for (var variable : windowVariables) {
                    for (var property : event.getProperties(variable.toUpperCase(Locale.ROOT))) {
                        for (var period : this.parsePeriods(((Property) property).getValue())) {
                            windows.add(new Interval(period.start().plus(offset), period.end().plus(offset)));
                        }
                    }
                }
            }
        }
        if (nonProductionTime) {
            windows.addAll(complement(merge(production), expandFrom, to));
        }
        return merge(windows).stream().filter(w -> w.end().isAfter(from) && w.start().isBefore(to)).toList();
    }

    /**
     * The state of the window at {@code now}: open if a window contains {@code now} and lasts at least
     * {@code minRemaining} longer; otherwise the next window within {@code horizon} that is at least that long.
     */
    public WindowState stateAt(Instant now, Collection<String> windowVariables, boolean nonProductionTime,
                               Duration minRemaining, Duration horizon) {
        var windows = this.windows(windowVariables, nonProductionTime, now, now.plus(horizon));
        for (var window : windows) {
            if (!window.start().isAfter(now) && window.end().isAfter(now)) {
                if (Duration.between(now, window.end()).compareTo(minRemaining) >= 0) {
                    return WindowState.open(window.end());
                }
            } else if (window.start().isAfter(now) && window.duration().compareTo(minRemaining) >= 0) {
                return WindowState.closed(window.start());
            }
        }
        return WindowState.closed(null);
    }

    /** Whether the calendar has at least one event with a start (shift or window); an empty calendar has none. */
    public boolean hasEvents() {
        return this.events().stream().anyMatch(event -> this.startOf(event).isPresent());
    }

    private List<VEvent> events() {
        return this.calendar.getComponents(Component.VEVENT);
    }

    /** DTSTART with its time zone (TZID), UTC or floating ({@code zone}). */
    private Optional<Instant> startOf(VEvent event) {
        return event.getStartDate().map(d -> this.toInstant(d.getDate()));
    }

    private List<Interval> occurrences(VEvent event, Instant from, Instant to) {
        var result = new ArrayList<Interval>();
        var dtStart = this.startOf(event);
        Optional<Instant> dtEnd = event.getEndDate(false).map(d -> this.toInstant(d.getDate()));
        var duration = event.getProperty(Property.DURATION).map(Property::getValue).flatMap(ProductionCalendar::parseDuration);
        var length = dtEnd.isPresent() && dtStart.isPresent() ? Duration.between(dtStart.get(), dtEnd.get())
                : duration.orElse(Duration.ZERO);
        if (event.getProperty(Property.RRULE).isEmpty() && event.getProperty(Property.RDATE).isEmpty()) {
            dtStart.ifPresent(start -> result.add(new Interval(start, start.plus(length))));
            return result;
        }
        Collection<? extends Period<? extends Temporal>> periods = event.calculateRecurrenceSet(
                new Period<>(ZonedDateTime.ofInstant(from, this.zone), ZonedDateTime.ofInstant(to, this.zone)));
        for (var period : periods) {
            var start = this.toInstant(period.getStart());
            var end = period.getEnd() != null ? this.toInstant(period.getEnd()) : start.plus(length);
            result.add(new Interval(start, end.isBefore(start) ? start : end));
        }
        return result;
    }

    /** Periods of an X- property: {@code start/end}, {@code start/duration} or {@code start-end} (IDTA example). */
    List<Interval> parsePeriods(String value) {
        var result = new ArrayList<Interval>();
        if (value == null) {
            return result;
        }
        for (var part : value.split(",")) {
            var text = part.trim().replaceAll("\\s+", "");
            if (text.isEmpty()) {
                continue;
            }
            String startText;
            String endText;
            var slash = text.indexOf('/');
            if (slash >= 0) {
                startText = text.substring(0, slash);
                endText = text.substring(slash + 1);
            } else {
                // 20240910T223000Z-20240910T230000Z: basic format has no '-', so the first one separates
                var dash = text.indexOf('-');
                if (dash < 0) {
                    throw new IllegalArgumentException("Period without end: " + text);
                }
                startText = text.substring(0, dash);
                endText = text.substring(dash + 1);
            }
            var start = this.parseInstant(startText)
                    .orElseThrow(() -> new IllegalArgumentException("Invalid period start: " + startText));
            Instant end;
            if (endText.startsWith("P") || endText.startsWith("+P")) {
                end = start.plus(parseDuration(endText)
                        .orElseThrow(() -> new IllegalArgumentException("Invalid period duration: " + endText)));
            } else {
                end = this.parseInstant(endText)
                        .orElseThrow(() -> new IllegalArgumentException("Invalid period end: " + endText));
            }
            if (end.isAfter(start)) {
                result.add(new Interval(start, end));
            }
        }
        return result;
    }

    private Optional<Instant> parseInstant(String text) {
        if (text == null) {
            return Optional.empty();
        }
        var value = text.trim();
        try {
            if (BASIC_DATE_TIME.matcher(value).matches()) {
                var local = LocalDateTime.parse(value.replace("Z", ""), BASIC_LOCAL);
                return Optional.of(value.endsWith("Z") ? local.toInstant(java.time.ZoneOffset.UTC)
                        : local.atZone(this.zone).toInstant());
            }
            if (value.matches("\\d{8}")) {
                return Optional.of(LocalDate.parse(value, DateTimeFormatter.BASIC_ISO_DATE).atStartOfDay(this.zone).toInstant());
            }
            return Optional.of(OffsetDateTime.parse(value).toInstant());
        } catch (DateTimeParseException e) {
            return Optional.empty();
        }
    }

    private Instant toInstant(Temporal temporal) {
        if (temporal instanceof Instant instant) {
            return instant;
        }
        if (temporal instanceof ZonedDateTime zoned) {
            return zoned.toInstant();
        }
        if (temporal instanceof OffsetDateTime offset) {
            return offset.toInstant();
        }
        if (temporal instanceof LocalDateTime local) {
            return local.atZone(this.zone).toInstant();
        }
        if (temporal instanceof LocalDate date) {
            return date.atStartOfDay(this.zone).toInstant();
        }
        throw new IllegalArgumentException("Unsupported date type " + temporal.getClass().getSimpleName());
    }

    /** RFC 5545 duration: P[n]W or P[n]DT[n]H[n]M[n]S, optionally signed. */
    static Optional<Duration> parseDuration(String text) {
        if (text == null) {
            return Optional.empty();
        }
        var value = text.trim().toUpperCase(Locale.ROOT);
        var negative = value.startsWith("-");
        if (value.startsWith("+") || value.startsWith("-")) {
            value = value.substring(1);
        }
        try {
            Duration duration;
            var weeks = Pattern.compile("P(\\d+)W").matcher(value);
            if (weeks.matches()) {
                duration = Duration.ofDays(7L * Long.parseLong(weeks.group(1)));
            } else {
                duration = Duration.parse(value);
            }
            return Optional.of(negative ? duration.negated() : duration);
        } catch (DateTimeParseException | NumberFormatException e) {
            return Optional.empty();
        }
    }

    static List<Interval> merge(List<Interval> intervals) {
        var sorted = new ArrayList<>(intervals);
        sorted.sort(Comparator.comparing(Interval::start));
        var merged = new ArrayList<Interval>();
        for (var interval : sorted) {
            if (!merged.isEmpty() && !interval.start().isAfter(merged.get(merged.size() - 1).end())) {
                var last = merged.remove(merged.size() - 1);
                merged.add(new Interval(last.start(), interval.end().isAfter(last.end()) ? interval.end() : last.end()));
            } else {
                merged.add(interval);
            }
        }
        return merged;
    }

    /** The gaps between merged, sorted {@code covered} intervals within {@code [from, to)}. */
    static List<Interval> complement(List<Interval> covered, Instant from, Instant to) {
        var gaps = new ArrayList<Interval>();
        var cursor = from;
        for (var interval : covered) {
            if (interval.start().isAfter(cursor)) {
                gaps.add(new Interval(cursor, interval.start().isBefore(to) ? interval.start() : to));
            }
            if (interval.end().isAfter(cursor)) {
                cursor = interval.end();
            }
            if (!cursor.isBefore(to)) {
                break;
            }
        }
        if (cursor.isBefore(to)) {
            gaps.add(new Interval(cursor, to));
        }
        return gaps;
    }

    /** A half-open time interval {@code [start, end)}. */
    public record Interval(Instant start, Instant end) {
        public Duration duration() {
            return Duration.between(this.start, this.end);
        }
    }

    /**
     * Window state at a moment: open until {@code openUntil}, or closed with the start of the next window
     * ({@code null} if none within the horizon).
     */
    public record WindowState(boolean open, Instant openUntil, Instant nextStart) {
        static WindowState open(Instant until) {
            return new WindowState(true, until, null);
        }

        static WindowState closed(Instant nextStart) {
            return new WindowState(false, null, nextStart);
        }
    }
}
