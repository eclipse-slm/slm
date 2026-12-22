package org.eclipse.slm.resource_management.features.production_windows;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.UUID;

/**
 * Decides whether the production window of a resource is open now (see {@link ProductionWindowProfile}). Fails closed: a
 * missing, stale or unreadable calendar, a missing value or an error keeps the window closed, with the reason in
 * {@link Evaluation#detail()}.
 */
@Component
public class ProductionWindowEvaluator {

    private final WindowSource aasSource;
    private final Clock clock;
    private final ZoneId defaultZone;
    private final Duration horizon;

    @Autowired
    public ProductionWindowEvaluator(WindowSource aasSource,
                            @Value("${resource-management.production-windows.default-time-zone:UTC}") String defaultZone,
                            @Value("${resource-management.production-windows.horizon:31d}") Duration horizon) {
        this(aasSource, Clock.systemUTC(), ZoneId.of(defaultZone), horizon);
    }

    ProductionWindowEvaluator(WindowSource aasSource, Clock clock, ZoneId defaultZone, Duration horizon) {
        this.aasSource = aasSource;
        this.clock = clock;
        this.defaultZone = defaultZone;
        this.horizon = horizon;
    }

    /** Timestamps further in the future than this are not trusted (they would count as fresh forever). */
    static final Duration CLOCK_SKEW = Duration.ofMinutes(5);

    public Evaluation evaluate(UUID resourceId, ProductionWindowProfile profile) {
        var now = this.clock.instant();
        try {
            Instant openUntil = null;
            var useCalendar = !profile.getWindowVariables().isEmpty() || profile.getNonProductionTime();
            if (useCalendar) {
                var document = this.aasSource.readCalendar(resourceId, profile.getCalendarSemanticId());
                if (document.isEmpty()) {
                    return Evaluation.closed("Resource has no production calendar (semantic id "
                            + profile.getCalendarSemanticId() + ")", null);
                }
                var calendar = ProductionCalendar.parse(document.get().ics(), this.defaultZone);
                if (profile.getNonProductionTime() && !calendar.hasEvents()) {
                    // without shifts every time would be non-production time: fail closed
                    return Evaluation.closed("Production calendar " + document.get().submodelId()
                            + " has no events (shifts or windows)", null);
                }
                var lastUpdate = calendar.lastUpdate();
                if (lastUpdate.isPresent() && lastUpdate.get().isAfter(now.plus(CLOCK_SKEW))) {
                    return Evaluation.closed("Production calendar " + document.get().submodelId()
                            + " was updated in the future (" + lastUpdate.get() + ")", null);
                }
                if (profile.getMaxCalendarAgeMinutes() != null) {
                    if (lastUpdate.isEmpty()) {
                        return Evaluation.closed("Production calendar " + document.get().submodelId()
                                + (calendar.hasEvents() ? " does not tell when it was updated (no DTSTAMP or LAST-MODIFIED)"
                                : " has no events (shifts or windows)"), null);
                    }
                    if (lastUpdate.get()
                            .isBefore(now.minus(Duration.ofMinutes(profile.getMaxCalendarAgeMinutes())))) {
                        return Evaluation.closed("Production calendar " + document.get().submodelId()
                                + " is older than " + profile.getMaxCalendarAgeMinutes() + " minutes", null);
                    }
                }
                var state = calendar.stateAt(now, profile.getWindowVariables(), profile.getNonProductionTime(),
                        Duration.ofMinutes(profile.getMinRemainingWindowMinutes()), this.horizon);
                if (!state.open()) {
                    return Evaluation.closed("No production window now"
                            + (state.nextStart() != null ? ", next from " + state.nextStart() : ""), state.nextStart());
                }
                openUntil = state.openUntil();
            }
            for (var condition : profile.getConditions()) {
                var failed = this.check(resourceId, condition, now);
                if (failed != null) {
                    return Evaluation.closed(failed, null);
                }
            }
            return Evaluation.open(openUntil);
        } catch (WindowSource.WindowSourceException | IllegalArgumentException e) {
            return Evaluation.closed(e.getMessage(), null);
        } catch (RuntimeException e) {
            // Fail closed: a window that cannot be evaluated is not open
            return Evaluation.closed("Production window could not be evaluated (" + e.getClass().getSimpleName() + ")", null);
        }
    }

    /** @return why the condition is not met, or null */
    String check(UUID resourceId, WindowCondition condition, Instant now) {
        var name = condition.getDescription() != null ? condition.getDescription() : condition.getIdShortPath();
        var value = this.aasSource.readValue(resourceId, condition.getSubmodelSemanticId(), condition.getIdShortPath());
        if (value.isEmpty()) {
            return "Condition '" + name + "': no value at " + condition.getIdShortPath();
        }
        if (condition.getTimestampPath() != null && condition.getMaxAgeSeconds() != null) {
            var timestamp = this.aasSource.readValue(resourceId, condition.getSubmodelSemanticId(), condition.getTimestampPath())
                    .flatMap(WindowSource::parseTimestamp);
            if (timestamp.isEmpty() || timestamp.get().isBefore(now.minusSeconds(condition.getMaxAgeSeconds()))) {
                return "Condition '" + name + "': value older than " + condition.getMaxAgeSeconds() + " s";
            }
            if (timestamp.get().isAfter(now.plus(CLOCK_SKEW))) {
                return "Condition '" + name + "': timestamp in the future (" + timestamp.get() + ")";
            }
        }
        if (!matches(condition.getOperator(), value.get(), condition)) {
            return "Condition '" + name + "' not met: " + condition.getIdShortPath() + " = '" + value.get() + "'";
        }
        return null;
    }

    static boolean matches(WindowConditionOperator operator, String value, WindowCondition condition) {
        var expected = condition.getValues();
        return switch (operator) {
            case EQUALS -> !expected.isEmpty() && value.equals(expected.get(0));
            case NOT_EQUALS -> !expected.isEmpty() && !value.equals(expected.get(0));
            case IN -> expected.contains(value);
            case NOT_IN -> !expected.contains(value);
            case LESS_THAN -> compare(value, expected) < 0;
            case GREATER_THAN -> compare(value, expected) > 0;
        };
    }

    /** Numeric comparison; not a number: no match (0 never satisfies < or >). */
    private static int compare(String value, java.util.List<String> expected) {
        if (expected.isEmpty()) {
            return 0;
        }
        try {
            return new BigDecimal(value.trim()).compareTo(new BigDecimal(expected.get(0).trim()));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /**
     * Result of an evaluation: open (until {@code openUntil}, if the calendar says), or closed with the reason and
     * the start of the next calendar window, if known.
     */
    public record Evaluation(boolean open, String detail, Instant openUntil, Instant nextWindowStart) {
        static Evaluation open(Instant openUntil) {
            return new Evaluation(true, "Production window open", openUntil, null);
        }

        static Evaluation closed(String detail, Instant nextWindowStart) {
            return new Evaluation(false, detail, null, nextWindowStart);
        }
    }
}
