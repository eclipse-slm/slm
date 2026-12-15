package org.eclipse.slm.service_management.features.change_requests.impl;

import jakarta.persistence.AttributeConverter;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.List;

/**
 * Stores a list of small value records as JSON text (they are only ever read with their change request). Subclasses
 * bind the element type.
 */
public abstract class JsonListConverter<T> implements AttributeConverter<List<T>, String> {

    static final JsonMapper MAPPER = JsonMapper.builder().findAndAddModules().build();

    private final TypeReference<List<T>> type;

    protected JsonListConverter(TypeReference<List<T>> type) {
        this.type = type;
    }

    @Override
    public String convertToDatabaseColumn(List<T> attribute) {
        return MAPPER.writeValueAsString(attribute == null ? List.of() : attribute);
    }

    @Override
    public List<T> convertToEntityAttribute(String dbData) {
        if (dbData == null || dbData.isBlank()) {
            return new ArrayList<>();
        }
        return new ArrayList<>(MAPPER.readValue(dbData, this.type));
    }
}
