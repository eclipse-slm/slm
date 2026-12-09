package org.eclipse.slm.resource_management.features.capabilities.persistence;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import org.eclipse.slm.common.providedservices.ProvidedServices;
import tools.jackson.databind.json.JsonMapper;

/** Stores {@link ProvidedServices} as JSON text (column {@code provided_services}). */
@Converter
public class ProvidedServicesConverter implements AttributeConverter<ProvidedServices, String> {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    @Override
    public String convertToDatabaseColumn(ProvidedServices value) {
        return value == null ? null : MAPPER.writeValueAsString(value);
    }

    @Override
    public ProvidedServices convertToEntityAttribute(String json) {
        return json == null || json.isBlank() ? null : MAPPER.readValue(json, ProvidedServices.class);
    }
}
