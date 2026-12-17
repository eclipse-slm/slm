package org.eclipse.slm.service_management.features.service_deployment.impl.gates;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Reads what a production window needs from the AAS of a resource (shell {@code Resource_<id>}): the production
 * calendar and property values. Every submodel is found by its semantic id among the submodel descriptors of the
 * shell in the AAS Registry, so it may be written by anyone who registers it there (MES adapter, driver, SLM).
 */
public interface GateAasSource {

    /**
     * The iCalendar of the calendar submodel ({@code calendar} file) of the resource; if the submodel has no file,
     * the one it inherits from ({@code inheritedFrom}, followed transitively).
     *
     * @return empty if the resource has no calendar submodel or no calendar is found along the inheritance
     * @throws GateSourceException if the AAS cannot be read
     */
    Optional<CalendarDocument> readCalendar(UUID resourceId, String calendarSemanticId);

    /**
     * The value of the property at {@code idShortPath} in the submodel of the resource with {@code semanticId}, as
     * text (empty: submodel or element missing, or no value).
     *
     * @throws GateSourceException if the AAS cannot be read
     */
    Optional<String> readValue(UUID resourceId, String submodelSemanticId, String idShortPath);

    /** An iCalendar and where it was found (the submodel id, for messages). */
    record CalendarDocument(String ics, String submodelId) {
    }

    /** The AAS could not be read (unreachable, untrusted endpoint, invalid content); the window stays closed. */
    class GateSourceException extends RuntimeException {
        public GateSourceException(String message) {
            super(message);
        }

        public GateSourceException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** Parses an xs:dateTime value of a timestamp property. */
    static Optional<Instant> parseTimestamp(String value) {
        if (value == null || value.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(java.time.OffsetDateTime.parse(value.trim()).toInstant());
        } catch (java.time.format.DateTimeParseException e) {
            try {
                return Optional.of(Instant.parse(value.trim()));
            } catch (java.time.format.DateTimeParseException e2) {
                return Optional.empty();
            }
        }
    }
}
