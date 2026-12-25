package org.eclipse.slm.service_management.features.service_deployment.impl.deployment;

import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrder;
import org.eclipse.slm.service_management.features.service_deployment.impl.deployment.dockercontainer.DockerContainerServiceOfferingOrderUtil;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.docker.container.DockerContainerDeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.MaskedSecretWithoutValueException;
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

import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedJobType;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedServiceJob;
import org.eclipse.slm.service_management.features.service_deployment.impl.gates.JobGateService;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferings.ServiceOfferingHandler;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions.ServiceOfferingVersionHandler;
import org.mockito.ArgumentCaptor;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.Optional;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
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

    private static ServiceOption passwordOption(String key, Object defaultValue) {
        return new ServiceOption("", key, key, "", ServiceOptionType.ENVIRONMENT_VARIABLE, defaultValue,
                ServiceOptionValueType.PASSWORD, false, true);
    }

    @Test
    @DisplayName("A masked password is ordered with its default value, other values stay")
    void maskedPasswordGetsItsDefaultValue() {
        var version = dockerContainerVersion(passwordOption("PW", "hunter2"), passwordOption("OWN", "default"),
                envOption("TEXT", "x", true));
        var order = order(new ServiceOptionValue("PW", "******"), new ServiceOptionValue("OWN", "mine"),
                new ServiceOptionValue("TEXT", "******"));

        ServiceOfferingOrderHandler.applyDefaultValuesOfMaskedServiceOptions(version, order);

        assertThat(values(order)).isEqualTo(Map.of("PW", "hunter2", "OWN", "mine", "TEXT", "******"));
        var withoutDefault = dockerContainerVersion(passwordOption("PW", null));
        assertThatThrownBy(() -> ServiceOfferingOrderHandler.applyDefaultValuesOfMaskedServiceOptions(withoutDefault,
                order(new ServiceOptionValue("PW", "******")))).isInstanceOf(MaskedSecretWithoutValueException.class);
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

    @Test
    @DisplayName("A deployment held back by the production window already has its service instance id and owners")
    @SuppressWarnings("unchecked")
    void deferredDeploymentKeepsInstanceIdAndOwners() throws Exception {
        var offeringHandler = mock(ServiceOfferingHandler.class);
        var versionHandler = mock(ServiceOfferingVersionHandler.class);
        var deploymentHandler = mock(ServiceDeploymentHandler.class);
        var jobGateService = mock(JobGateService.class);
        var handler = new ServiceOfferingOrderHandler(offeringHandler, versionHandler, deploymentHandler, null, null,
                null, null, null, jobGateService);
        var offeringId = UUID.randomUUID();
        var version = dockerContainerVersion();
        var resourceId = UUID.randomUUID();
        var changeRequestId = UUID.randomUUID();
        when(versionHandler.getServiceOfferingVersionById(offeringId, version.getId())).thenReturn(version);
        when(deploymentHandler.getResourceIdOfCapabilityService(any(), any())).thenReturn(resourceId);
        var fill = ArgumentCaptor.forClass(Consumer.class);
        var instanceId = ArgumentCaptor.forClass(UUID.class);
        var waiting = new GatedServiceJob();
        when(jobGateService.gate(eq(GatedJobType.DEPLOY), eq(resourceId), instanceId.capture(), eq("user-1"),
                eq(changeRequestId), any(), fill.capture())).thenReturn(Optional.of(waiting));
        var order = order();
        order.setOnBehalfOf("user-1");
        order.setChangeRequestId(changeRequestId);
        order.setOwners(List.of("/groups/line-1"));
        var jwt = new JwtAuthenticationToken(Jwt.withTokenValue("t").header("alg", "none").claim("sub", "system")
                .claim("azp", "service-management").build());

        var result = handler.orderServiceOfferingById(offeringId, version.getId(), order, jwt);

        assertThat(result).containsSame(waiting);
        // a change request that executes this order finds its instance (and completes when the deferred job ends)
        assertThat(order.getServiceInstanceId()).isNotNull().isEqualTo(instanceId.getValue());
        fill.getValue().accept(waiting);
        assertThat(waiting.getOwners()).containsExactly("/groups/line-1");
        verify(deploymentHandler, never()).deployServiceOfferingToResource(any(), any(), any());
    }
}
