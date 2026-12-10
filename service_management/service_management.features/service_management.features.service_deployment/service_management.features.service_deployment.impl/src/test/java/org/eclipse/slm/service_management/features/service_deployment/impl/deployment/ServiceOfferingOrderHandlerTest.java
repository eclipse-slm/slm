package org.eclipse.slm.service_management.features.service_deployment.impl.deployment;

import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrder;
import org.eclipse.slm.service_management.features.service_deployment.impl.deployment.dockercontainer.DockerContainerServiceOfferingOrderUtil;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.docker.container.DockerContainerDeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOption;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionCategory;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionType;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionValue;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionValueType;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersion;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ServiceOfferingOrderHandlerTest {

    private static ServiceOption envOption(String key, Object defaultValue, boolean editable) {
        return new ServiceOption("", key, key, "", ServiceOptionType.ENVIRONMENT_VARIABLE, defaultValue,
                ServiceOptionValueType.STRING, false, editable);
    }

    private static ServiceOfferingVersion dockerContainerVersion(ServiceOption... serviceOptions) {
        var definition = new DockerContainerDeploymentDefinition();
        definition.setImageRepository("nginx");
        definition.setImageTag("latest");
        var version = new ServiceOfferingVersion(UUID.randomUUID(), null, "1.0.0", definition);
        version.setServiceOptionCategories(List.of(new ServiceOptionCategory(1L, "Environment", List.of(serviceOptions))));
        return version;
    }

    private static ServiceOrder order(ServiceOptionValue... serviceOptionValues) {
        var order = new ServiceOrder();
        order.setServiceOptionValues(new ArrayList<>(List.of(serviceOptionValues)));
        return order;
    }

    private static Map<String, Object> values(ServiceOrder order) {
        return order.getServiceOptionValues().stream()
                .collect(Collectors.toMap(ServiceOptionValue::getServiceOptionId, ServiceOptionValue::getValue));
    }

    @Test
    @DisplayName("Non-editable options get their default value, editable ones keep the ordered value")
    void nonEditableOptionsGetDefaultValue() {
        var version = dockerContainerVersion(
                envOption("FIXED", "default", false),
                envOption("MISSING", "default-missing", false),
                envOption("NO_DEFAULT", null, false),
                envOption("EDITABLE", "default-editable", true));
        var order = order(
                new ServiceOptionValue("FIXED", "changed"),
                new ServiceOptionValue("NO_DEFAULT", "changed"),
                new ServiceOptionValue("EDITABLE", "changed"));

        ServiceOfferingOrderHandler.applyDefaultValuesOfNonEditableServiceOptions(version, order);

        assertThat(values(order)).containsExactlyInAnyOrderEntriesOf(Map.of(
                "FIXED", "default",
                "MISSING", "default-missing",
                "EDITABLE", "changed"));
    }

    @Test
    @DisplayName("A Docker container order with values for non-editable options (as sent by the UI) is deployable")
    void dockerContainerOrderWithNonEditableOptions() {
        var version = dockerContainerVersion(
                envOption("FIXED", "default", false),
                envOption("EDITABLE", "default-editable", true));
        var order = order(
                new ServiceOptionValue("FIXED", "default"),
                new ServiceOptionValue("EDITABLE", "changed"));

        ServiceOfferingOrderHandler.applyDefaultValuesOfNonEditableServiceOptions(version, order);
        var environmentVariables = DockerContainerServiceOfferingOrderUtil
                .generateDockerContainerEnvironmentVariables(version, order.getServiceOptionValues());

        assertThat(environmentVariables).containsExactlyInAnyOrderEntriesOf(Map.of(
                "FIXED", "default",
                "EDITABLE", "changed"));
    }

    @Test
    @DisplayName("A value for an option that is not defined is rejected")
    void unknownOptionIsRejected() {
        var version = dockerContainerVersion(envOption("FIXED", "default", false));
        var order = order(new ServiceOptionValue("UNKNOWN", "x"));

        assertThatThrownBy(() -> DockerContainerServiceOfferingOrderUtil
                .generateDockerContainerEnvironmentVariables(version, order.getServiceOptionValues()))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
