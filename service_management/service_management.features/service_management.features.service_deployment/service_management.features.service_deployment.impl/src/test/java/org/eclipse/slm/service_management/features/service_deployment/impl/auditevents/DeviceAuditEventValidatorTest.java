package org.eclipse.slm.service_management.features.service_deployment.impl.auditevents;

import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEvent;
import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventBatchTooLargeException;
import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventError;
import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventValidationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.eclipse.slm.service_management.features.service_deployment.impl.auditevents.AuditEventTestData.event;

class DeviceAuditEventValidatorTest {

    private DeviceAuditEventProperties properties;
    private DeviceAuditEventValidator validator;

    @BeforeEach
    void setUp() {
        properties = new DeviceAuditEventProperties();
        validator = new DeviceAuditEventValidator(properties);
    }

    @Test
    void validEventIsParsedAndTrimmed() {
        var eventId = UUID.randomUUID();
        var event = event(eventId);
        event.setAction("  LOCAL_ROLLBACK ");
        event.setOccurredAt("2026-12-15T11:15:30.123456789+01:00");
        event.setAdditionalField("sequence", 42);

        var result = validator.validate(List.of(event));

        assertThat(result).hasSize(1);
        var validated = result.get(0);
        assertThat(validated.eventId()).isEqualTo(eventId);
        assertThat(validated.occurredAt()).isEqualTo(Instant.parse("2026-12-15T10:15:30.123Z"));
        assertThat(validated.action()).isEqualTo("LOCAL_ROLLBACK");
        assertThat(validated.details()).containsEntry("reason", "offline");
        assertThat(validated.additionalFields()).containsEntry("sequence", 42);
    }

    @Test
    void anyNonEmptyActionIsAccepted() {
        var event = event(UUID.randomUUID());
        event.setAction("SOMETHING_NEW_THE_SLM_DOES_NOT_KNOW");

        assertThat(validator.validate(List.of(event))).hasSize(1);
    }

    @Test
    void optionalFieldsMayBeMissing() {
        var event = new DeviceAuditEvent();
        event.setEventId(UUID.randomUUID().toString());
        event.setOccurredAt("2026-12-15T10:15:30Z");
        event.setSource("edge-guard@host-1");
        event.setAction("ESCALATED");

        var validated = validator.validate(List.of(event)).get(0);

        assertThat(validated.actor()).isNull();
        assertThat(validated.policyId()).isNull();
        assertThat(validated.details()).isEmpty();
    }

    @Test
    void emptyBatchIsValid() {
        assertThat(validator.validate(List.of())).isEmpty();
    }

    @Test
    void wholeBatchIsRejectedWithErrorsOfAllInvalidEvents() {
        var valid = event(UUID.randomUUID());
        var missingFields = new DeviceAuditEvent();
        var invalidTypes = event(UUID.randomUUID());
        invalidTypes.setEventId("not-a-uuid");
        invalidTypes.setOccurredAt("yesterday");
        invalidTypes.setDetails(List.of("not", "an", "object"));

        var exception = catchThrowableOfType(DeviceAuditEventValidationException.class,
                () -> validator.validate(List.of(valid, missingFields, invalidTypes)));

        assertThat(exception.getErrors())
                .extracting(DeviceAuditEventError::getIndex, DeviceAuditEventError::getField)
                .containsExactlyInAnyOrder(
                        org.assertj.core.groups.Tuple.tuple(1, "eventId"),
                        org.assertj.core.groups.Tuple.tuple(1, "occurredAt"),
                        org.assertj.core.groups.Tuple.tuple(1, "action"),
                        org.assertj.core.groups.Tuple.tuple(1, "source"),
                        org.assertj.core.groups.Tuple.tuple(2, "eventId"),
                        org.assertj.core.groups.Tuple.tuple(2, "occurredAt"),
                        org.assertj.core.groups.Tuple.tuple(2, "details"));
        assertThat(exception.getErrors()).filteredOn(e -> e.getIndex() == 2)
                .allSatisfy(e -> assertThat(e.getEventId()).isEqualTo("not-a-uuid"));
        assertThat(exception.getMessage()).startsWith("2 of the submitted events are invalid");
    }

    @Test
    void nullEntryIsReported() {
        var events = new ArrayList<DeviceAuditEvent>();
        events.add(null);

        var exception = catchThrowableOfType(DeviceAuditEventValidationException.class,
                () -> validator.validate(events));

        assertThat(exception.getErrors()).singleElement()
                .satisfies(e -> assertThat(e.getField()).isEqualTo("event"));
    }

    @Test
    void blankActionIsRejected() {
        var event = event(UUID.randomUUID());
        event.setAction("   ");

        var exception = catchThrowableOfType(DeviceAuditEventValidationException.class,
                () -> validator.validate(List.of(event)));

        assertThat(exception.getErrors()).singleElement()
                .satisfies(e -> assertThat(e.getField()).isEqualTo("action"));
    }

    @Test
    void tooLongActionIsRejected() {
        properties.setMaxActionLength(10);
        var event = event(UUID.randomUUID());

        var exception = catchThrowableOfType(DeviceAuditEventValidationException.class,
                () -> validator.validate(List.of(event)));

        assertThat(exception.getErrors()).singleElement()
                .satisfies(e -> assertThat(e.getField()).isEqualTo("action"));
    }

    @Test
    void tooLongSummaryIsRejected() {
        properties.setMaxSummaryLength(5);
        var event = event(UUID.randomUUID());

        var exception = catchThrowableOfType(DeviceAuditEventValidationException.class,
                () -> validator.validate(List.of(event)));

        assertThat(exception.getErrors()).singleElement()
                .satisfies(e -> assertThat(e.getField()).isEqualTo("summary"));
    }

    @Test
    void tooLargeDetailsAreRejected() {
        properties.setMaxDetailsBytes(20);
        var event = event(UUID.randomUUID());

        var exception = catchThrowableOfType(DeviceAuditEventValidationException.class,
                () -> validator.validate(List.of(event)));

        assertThat(exception.getErrors()).singleElement()
                .satisfies(e -> assertThat(e.getField()).isEqualTo("details"));
    }

    @Test
    void tooLargeBatchIsRejected() {
        properties.setMaxBatchSize(2);
        var events = List.of(event(UUID.randomUUID()), event(UUID.randomUUID()), event(UUID.randomUUID()));

        assertThatThrownBy(() -> validator.validate(events))
                .isInstanceOf(DeviceAuditEventBatchTooLargeException.class)
                .hasMessageContaining("at most 2");
    }

    @Test
    void batchOfMaxSizeIsAccepted() {
        properties.setMaxBatchSize(2);

        assertThat(validator.validate(List.of(event(UUID.randomUUID()), event(UUID.randomUUID())))).hasSize(2);
    }
}
