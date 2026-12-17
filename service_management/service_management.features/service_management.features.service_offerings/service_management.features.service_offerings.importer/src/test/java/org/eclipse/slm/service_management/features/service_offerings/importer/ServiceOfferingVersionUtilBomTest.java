package org.eclipse.slm.service_management.features.service_offerings.importer;

import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceOfferingReferencedFileNotFound;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ServiceOfferingVersionUtilBomTest {

    @TempDir
    Path directory;

    @Test
    void readsTheReferencedBomFile() throws Exception {
        var bom = "{\"bomFormat\":\"CycloneDX\",\"specVersion\":\"1.6\"}";
        Files.writeString(directory.resolve("bom.cdx.json"), bom);

        assertThat(ServiceOfferingVersionUtil.readBillOfMaterials("bom.cdx.json", directory.toFile())).isEqualTo(bom);
    }

    @Test
    void noFileReferencedMeansNoBom() throws Exception {
        assertThat(ServiceOfferingVersionUtil.readBillOfMaterials(null, directory.toFile())).isNull();
        assertThat(ServiceOfferingVersionUtil.readBillOfMaterials(" ", directory.toFile())).isNull();
    }

    @Test
    void missingFileOrFileOutsideTheDirectoryIsAnError() throws Exception {
        Files.writeString(directory.getParent().resolve("outside.json"), "{}");

        assertThatThrownBy(() -> ServiceOfferingVersionUtil.readBillOfMaterials("missing.json", directory.toFile()))
                .isInstanceOf(ServiceOfferingReferencedFileNotFound.class);
        assertThatThrownBy(() -> ServiceOfferingVersionUtil.readBillOfMaterials("../outside.json", directory.toFile()))
                .isInstanceOf(ServiceOfferingReferencedFileNotFound.class);
    }
}
