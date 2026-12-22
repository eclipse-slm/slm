package org.eclipse.slm.service_management.features.service_offerings.impl.aas;

import org.eclipse.digitaltwin.aas4j.v3.model.Property;
import org.eclipse.digitaltwin.aas4j.v3.model.SubmodelElementCollection;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceOffering;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.docker.compose.DockerComposeDeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersion;
import org.eclipse.slm.service_management.features.service_offerings.api.servicevendors.ServiceVendor;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class SoftwareNameplateSubmodelTest {

    private static ServiceOfferingVersion version(String composeFile) {
        var vendor = new ServiceVendor(UUID.randomUUID());
        vendor.setName("Vendor");
        var offering = new ServiceOffering(UUID.randomUUID());
        offering.setName("Offering");
        offering.setServiceVendor(vendor);
        var definition = new DockerComposeDeploymentDefinition();
        definition.setComposeFile(composeFile);
        return new ServiceOfferingVersion(UUID.randomUUID(), offering, "1.2.3", definition);
    }

    private static String property(org.eclipse.digitaltwin.aas4j.v3.model.Submodel submodel, String idShort) {
        var smc = (SubmodelElementCollection) submodel.getSubmodelElements().get(0);
        return smc.getValue().stream().filter(e -> idShort.equals(e.getIdShort()))
                .map(e -> ((Property) e).getValue()).findFirst().orElse(null);
    }

    @Test
    void containsDatesAndChecksumOfTheDeploymentDefinition() {
        var a = new SoftwareNameplateSubmodel(version("services: {a: {}}"));
        var b = new SoftwareNameplateSubmodel(version("services: {b: {}}"));

        assertThat(property(a, "InstallationChecksum")).startsWith("sha256:").hasSize(7 + 64);
        assertThat(property(a, "InstallationChecksum")).isNotEqualTo(property(b, "InstallationChecksum"));
        assertThat(property(a, "BuildDate")).matches("\\d{4}-\\d{2}-\\d{2}");
        assertThat(property(a, "ReleaseDate")).matches("\\d{4}-\\d{2}-\\d{2}");
        assertThat(property(a, "Version")).isEqualTo("1.2.3");
    }

    @Test
    void theUriOfTheProductIdentifiesTheOfferingVersion() {
        var v = version("x");
        var s = new SoftwareNameplateSubmodel(v);
        assertThat(property(s, "URIOfTheProduct")).isEqualTo("urn:slm:service-offering-version:" + v.getId());
    }

    @Test
    void instanceNameplateUsesGivenIds() {
        var s = new SoftwareNameplateSubmodel(version("x"), "SoftwareNameplate-Instance-1", "SoftwareNameplate_Instance_1");
        assertThat(s.getId()).isEqualTo("SoftwareNameplate-Instance-1");
        assertThat(s.getIdShort()).isEqualTo("SoftwareNameplate_Instance_1");
    }
}
