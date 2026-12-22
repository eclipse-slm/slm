package org.eclipse.slm.resource_management.common.resources.search;

import org.eclipse.digitaltwin.aas4j.v3.model.MultiLanguageProperty;
import org.eclipse.digitaltwin.aas4j.v3.model.Property;
import org.eclipse.digitaltwin.aas4j.v3.model.Submodel;
import org.eclipse.digitaltwin.aas4j.v3.model.SubmodelElement;
import org.eclipse.slm.resource_management.common.aas.AasClientSupport;
import org.eclipse.slm.resource_management.common.aas.submodels.digitalnameplate.DigitalNameplateV3;

import java.util.Optional;

/** Product and manufacturer of a digital nameplate, as shown in the device list; null: unknown. */
record NameplateValues(String product, String manufacturer) {

    /** Placeholder for mandatory properties of the nameplate that are not known. */
    static final String NOT_AVAILABLE = "N/A";

    static final int MAX_LENGTH = 255;

    static NameplateValues of(DigitalNameplateV3 nameplate) {
        return new NameplateValues(
                known(nameplate.getManufacturerProductDesignation())
                        .or(() -> known(nameplate.getManufacturerProductType())).orElse(null),
                known(nameplate.getManufacturerName()).orElse(null));
    }

    static NameplateValues of(Submodel nameplate) {
        return new NameplateValues(
                value(nameplate, "ManufacturerProductDesignation")
                        .or(() -> value(nameplate, "ManufacturerProductType")).orElse(null),
                value(nameplate, "ManufacturerName").orElse(null));
    }

    /** These values, completed with the ones of another nameplate. */
    NameplateValues or(NameplateValues other) {
        return new NameplateValues(product != null ? product : other.product,
                manufacturer != null ? manufacturer : other.manufacturer);
    }

    private static Optional<String> value(Submodel nameplate, String idShort) {
        if (nameplate.getSubmodelElements() == null) {
            return Optional.empty();
        }
        return AasClientSupport.findSubmodelElement(nameplate.getSubmodelElements(), idShort)
                .flatMap(NameplateValues::text);
    }

    /** The value of a Property, or of a MultiLanguageProperty (English preferred, otherwise the first language). */
    private static Optional<String> text(SubmodelElement element) {
        if (element instanceof Property property) {
            return known(property.getValue());
        }
        if (element instanceof MultiLanguageProperty property && property.getValue() != null) {
            return property.getValue().stream()
                    .filter(text -> text.getLanguage() != null && text.getLanguage().toLowerCase().startsWith("en"))
                    .findFirst()
                    .or(() -> property.getValue().stream().findFirst())
                    .flatMap(text -> known(text.getText()));
        }
        return Optional.empty();
    }

    private static Optional<String> known(String value) {
        return Optional.ofNullable(value).map(String::strip)
                .filter(v -> !v.isEmpty() && !v.equalsIgnoreCase(NOT_AVAILABLE))
                .map(v -> v.length() > MAX_LENGTH ? v.substring(0, MAX_LENGTH) : v);
    }
}
