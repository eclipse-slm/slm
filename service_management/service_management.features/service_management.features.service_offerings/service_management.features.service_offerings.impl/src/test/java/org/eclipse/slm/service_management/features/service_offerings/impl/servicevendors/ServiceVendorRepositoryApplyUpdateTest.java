package org.eclipse.slm.service_management.features.service_offerings.impl.servicevendors;

import org.eclipse.slm.service_management.features.service_offerings.api.servicevendors.ServiceVendor;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

public class ServiceVendorRepositoryApplyUpdateTest {

    private static ServiceVendor savedServiceVendor(UUID id) {
        var serviceVendor = new ServiceVendor(id);
        serviceVendor.setName("old name");
        serviceVendor.setDescription("old description");
        serviceVendor.setLogo(new byte[] { 1, 2, 3, 4 });
        return serviceVendor;
    }

    @Test
    void replacesFieldsAndLogo() {
        var id = UUID.randomUUID();
        var saved = savedServiceVendor(id);
        var update = new ServiceVendor(id);
        update.setName("new name");
        update.setDescription("");
        update.setLogo(new byte[] { 9 });

        ServiceVendorRepository.applyUpdate(saved, update);

        assertThat(saved.getName()).isEqualTo("new name");
        assertThat(saved.getDescription()).isEmpty();
        assertThat(saved.getLogo()).containsExactly(9);
    }

    @Test
    void keepsLogoIfUpdateHasNone() {
        var id = UUID.randomUUID();
        var saved = savedServiceVendor(id);
        var update = new ServiceVendor(id);
        update.setName("new name");

        ServiceVendorRepository.applyUpdate(saved, update);

        assertThat(saved.getLogo()).containsExactly(1, 2, 3, 4);
    }
}
