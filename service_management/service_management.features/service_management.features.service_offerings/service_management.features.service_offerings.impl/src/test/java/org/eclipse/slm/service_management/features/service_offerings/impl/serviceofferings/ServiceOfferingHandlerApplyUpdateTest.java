package org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferings;

import org.eclipse.slm.service_management.features.service_offerings.api.servicecategories.ServiceOfferingCategory;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceOffering;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceOfferingCreateOrUpdateRequest;
import org.eclipse.slm.service_management.features.service_offerings.api.servicevendors.ServiceVendor;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

public class ServiceOfferingHandlerApplyUpdateTest {

    private static ServiceOffering savedServiceOffering(ServiceVendor vendor, ServiceOfferingCategory category) {
        var serviceOffering = new ServiceOffering(UUID.randomUUID());
        serviceOffering.setName("old name");
        serviceOffering.setDescription("old description");
        serviceOffering.setShortDescription("old short description");
        serviceOffering.setCoverImage(new byte[] { 1, 2, 3, 4 });
        serviceOffering.setServiceVendor(vendor);
        serviceOffering.setServiceCategory(category);
        return serviceOffering;
    }

    @Test
    void replacesFieldsAndCoverImage() {
        var saved = savedServiceOffering(new ServiceVendor(UUID.randomUUID()), new ServiceOfferingCategory("c"));
        var update = new ServiceOfferingCreateOrUpdateRequest("new name", "new description", "new short description",
                2L, UUID.randomUUID());
        update.setCoverImage(new byte[] { 9 });

        ServiceOfferingHandler.applyUpdate(saved, update);

        assertThat(saved.getName()).isEqualTo("new name");
        assertThat(saved.getDescription()).isEqualTo("new description");
        assertThat(saved.getShortDescription()).isEqualTo("new short description");
        assertThat(saved.getCoverImage()).containsExactly(9);
    }

    @Test
    void keepsCoverImageIfUpdateHasNone() {
        var saved = savedServiceOffering(new ServiceVendor(UUID.randomUUID()), new ServiceOfferingCategory("c"));
        var update = new ServiceOfferingCreateOrUpdateRequest("n", "d", "s", 2L, UUID.randomUUID());

        ServiceOfferingHandler.applyUpdate(saved, update);

        assertThat(saved.getCoverImage()).containsExactly(1, 2, 3, 4);
    }

    @Test
    void doesNotTouchLinkedVendorAndCategory() {
        var vendorId = UUID.randomUUID();
        var vendor = new ServiceVendor(vendorId);
        var category = new ServiceOfferingCategory("c");
        category.setId(1L);
        var saved = savedServiceOffering(vendor, category);
        var update = new ServiceOfferingCreateOrUpdateRequest("n", "d", "s", 2L, UUID.randomUUID());

        ServiceOfferingHandler.applyUpdate(saved, update);

        assertThat(saved.getServiceVendor()).isSameAs(vendor);
        assertThat(vendor.getId()).isEqualTo(vendorId);
        assertThat(saved.getServiceCategory()).isSameAs(category);
        assertThat(category.getId()).isEqualTo(1L);
        assertThat(saved.getId()).isNotEqualTo(update.getId());
    }
}
