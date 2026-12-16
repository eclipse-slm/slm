package org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions;

import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.filearchive.FileArchiveDeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersion;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ServiceOfferingVersionContentHashTest {

    private static ServiceOfferingVersion version(String version, String sha256) {
        var definition = new FileArchiveDeploymentDefinition();
        definition.setArchivePath("/x/archive.tar.gz");
        definition.setArchiveFilename("a.tar.gz");
        definition.setArchiveType("tar.gz");
        definition.setSha256(sha256);
        return new ServiceOfferingVersion(null, null, version, definition);
    }

    @Test
    void sameContentSameHash() {
        assertThat(version("1.0", "aa").getContentHash()).isEqualTo(version("1.0", "aa").getContentHash()).hasSize(64);
    }

    @Test
    void changedFileOrVersionChangesHash() {
        var base = version("1.0", "aa").getContentHash();
        assertThat(version("1.0", "bb").getContentHash()).isNotEqualTo(base);
        assertThat(version("1.1", "aa").getContentHash()).isNotEqualTo(base);
    }

    @Test
    void changedPortsChangeHash() {
        var v = version("1.0", "aa");
        var base = v.getContentHash();
        v.setServicePorts(java.util.List.of(8080));
        assertThat(v.getContentHash()).isNotEqualTo(base);
    }
}
