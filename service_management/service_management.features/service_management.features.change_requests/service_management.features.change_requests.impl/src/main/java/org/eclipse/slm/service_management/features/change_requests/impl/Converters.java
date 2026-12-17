package org.eclipse.slm.service_management.features.change_requests.impl;

import jakarta.persistence.Converter;
import org.eclipse.slm.service_management.features.change_requests.api.Approval;
import org.eclipse.slm.service_management.features.change_requests.api.Change;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestLogEntry;
import org.eclipse.slm.service_management.features.change_requests.api.Evidence;
import org.eclipse.slm.service_management.features.change_requests.api.ServiceOptionValueInput;
import tools.jackson.core.type.TypeReference;

/** The JSON converters of the list columns of {@link ChangeRequestEntity}. */
public final class Converters {

    private Converters() {
    }

    @Converter
    public static class ChangeListConverter extends JsonListConverter<Change> {
        public ChangeListConverter() {
            super(new TypeReference<>() { });
        }
    }

    @Converter
    public static class EvidenceListConverter extends JsonListConverter<Evidence> {
        public EvidenceListConverter() {
            super(new TypeReference<>() { });
        }
    }

    @Converter
    public static class ApprovalListConverter extends JsonListConverter<Approval> {
        public ApprovalListConverter() {
            super(new TypeReference<>() { });
        }
    }

    @Converter
    public static class LogListConverter extends JsonListConverter<ChangeRequestLogEntry> {
        public LogListConverter() {
            super(new TypeReference<>() { });
        }
    }

    @Converter
    public static class OptionValueListConverter extends JsonListConverter<ServiceOptionValueInput> {
        public OptionValueListConverter() {
            super(new TypeReference<>() { });
        }
    }

    @Converter
    public static class StringListConverter extends JsonListConverter<String> {
        public StringListConverter() {
            super(new TypeReference<>() { });
        }
    }
}
