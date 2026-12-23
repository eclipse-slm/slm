package org.eclipse.slm.resource_management.features.importer;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/** The template offered in the documentation can be imported as it is, including its empty rows. */
class ExcelImporterTemplateTest {

    @Test
    void readsTheTemplateOfTheDocumentation() throws Exception {
        var template = Path.of("../../../docs/public/files/importer/devices.xlsx");

        try (var file = Files.newInputStream(template)) {
            var importDefinition = new ExcelImporter().importExcel(file);

            assertThat(importDefinition.getLocations()).isNotEmpty();
            assertThat(importDefinition.getCapabilities()).isNotEmpty();
            // The sample device is not marked as resource
            assertThat(importDefinition.getDevices()).isEmpty();
        }
    }
}
