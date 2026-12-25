package org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances;

import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrder;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstanceDetails;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOption;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionCategory;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionType;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionValue;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionValueType;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionWithCurrentValue;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersion;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferings.ServiceOfferingWriteGuard;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions.ServiceOfferingVersionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ServiceInstanceSecretsTest {

    private final UUID offeringId = UUID.randomUUID();
    private final ServiceOfferingVersionHandler versions = mock(ServiceOfferingVersionHandler.class);
    private final ServiceOfferingWriteGuard guard = mock(ServiceOfferingWriteGuard.class);
    private final ServiceInstanceSecrets secrets = new ServiceInstanceSecrets(versions, guard);
    private final ServiceOption password = new ServiceOption("", "PW", "PW", "", ServiceOptionType.ENVIRONMENT_VARIABLE,
            "hunter2", ServiceOptionValueType.PASSWORD, true, true);

    @BeforeEach
    void setUp() throws Exception {
        var version = new ServiceOfferingVersion(UUID.randomUUID(), null, "1.0.0", null);
        version.setServiceOptionCategories(List.of(new ServiceOptionCategory(1L, "Common", List.of(password))));
        when(versions.getServiceOfferingVersionsOfServiceOffering(offeringId)).thenReturn(List.of(version));
    }

    private ServiceInstanceDetails details(String value) {
        var order = new ServiceOrder(UUID.randomUUID());
        order.setReason("why");
        order.setServiceOptionValues(List.of(new ServiceOptionValue("PW", value)));
        return new ServiceInstanceDetails(UUID.randomUUID(), offeringId, UUID.randomUUID(), new Date(), new Date(),
                List.of(), List.of(), Map.of(), List.of(new ServiceOptionWithCurrentValue(password, value)),
                UUID.randomUUID(), List.of(order));
    }

    @Test
    void defaultPasswordIsMaskedInOptionsAndOrdersWithoutChangingTheOrder() throws Exception {
        var details = details("hunter2");

        var masked = secrets.mask(details);

        assertThat(masked.getServiceOptions().get(0).getCurrentValue()).isEqualTo("******");
        assertThat(masked.getServiceOptions().get(0).getDefaultValue()).isEqualTo("******");
        var order = masked.getOrderHistory().get(0);
        assertThat(order.getServiceOptionValues()).containsExactly(new ServiceOptionValue("PW", "******"));
        assertThat(order.getReason()).isEqualTo("why");
        assertThat(order.getId()).isEqualTo(details.getOrderHistory().get(0).getId());
        assertThat(details.getOrderHistory().get(0).getServiceOptionValues())
                .containsExactly(new ServiceOptionValue("PW", "hunter2"));
        assertThat(password.getDefaultValue()).isEqualTo("hunter2");
    }

    @Test
    void passwordEnteredWithTheOrderIsReturnedButNotTheDefault() throws Exception {
        var option = secrets.mask(details("mine")).getServiceOptions().get(0);

        assertThat(option.getCurrentValue()).isEqualTo("mine");
        assertThat(option.getDefaultValue()).isEqualTo("******");
    }

    @Test
    void developersOfTheVendorSeeTheValues() throws Exception {
        when(guard.maySeeSecrets(offeringId)).thenReturn(true);
        var details = details("hunter2");

        assertThat(secrets.mask(details)).isSameAs(details);
    }
}
