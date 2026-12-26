package org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances;

import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrder;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstance;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstanceDetails;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.ServiceOfferingNotFoundException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOption;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionValue;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionWithCurrentValue;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.OfferingSecrets;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferings.ServiceOfferingWriteGuard;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions.ServiceOfferingVersionHandler;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Masks the default values of PASSWORD options in the orders and details of a service instance, for callers who do not
 * see them in the service offering either. Values entered with the order are returned as before.
 */
@Component
public class ServiceInstanceSecrets {

    private final ServiceOfferingVersionHandler serviceOfferingVersionHandler;

    private final ServiceOfferingWriteGuard writeGuard;

    public ServiceInstanceSecrets(ServiceOfferingVersionHandler serviceOfferingVersionHandler,
                                  ServiceOfferingWriteGuard writeGuard) {
        this.serviceOfferingVersionHandler = serviceOfferingVersionHandler;
        this.writeGuard = writeGuard;
    }

    ServiceInstanceDetails mask(ServiceInstanceDetails details) throws ServiceOfferingNotFoundException {
        var secrets = this.hiddenDefaults(details.getServiceOfferingId());
        if (secrets.isEmpty()) {
            return details;
        }
        var options = details.getServiceOptions().stream().map(option -> {
            var secret = secrets.containsKey(option.getId());
            var copy = new ServiceOptionWithCurrentValue(option, masked(secrets, option.getId(), option.getCurrentValue()));
            if (secret && option.getDefaultValue() != null) {
                copy.setDefaultValue(OfferingSecrets.MASK);
            }
            return copy;
        }).toList();
        return new ServiceInstanceDetails(details.getId(), details.getServiceOfferingId(),
                details.getServiceOfferingVersionId(), details.getInitialCreation(), details.getLastUpdate(),
                details.getTags(), details.getGroupIds(), details.getMetaData(), options,
                details.getDeploymentCapabilityServiceId(), mask(details.getOrderHistory(), secrets));
    }

    List<ServiceOrder> mask(ServiceInstance serviceInstance, List<ServiceOrder> orders) throws ServiceOfferingNotFoundException {
        return mask(orders, this.hiddenDefaults(serviceInstance.getServiceOfferingId()));
    }

    private static List<ServiceOrder> mask(List<ServiceOrder> orders, Map<String, Set<String>> secrets) {
        if (secrets.isEmpty()) {
            return orders;
        }
        return orders.stream().map(order -> {
            // A copy: the order is a JPA entity. copyProperties does not copy its id
            var copy = new ServiceOrder(order.getId());
            BeanUtils.copyProperties(order, copy);
            copy.setServiceOptionValues(order.getServiceOptionValues().stream()
                    .map(v -> new ServiceOptionValue(v.getServiceOptionId(), masked(secrets, v.getServiceOptionId(), v.getValue())))
                    .toList());
            return copy;
        }).toList();
    }

    private static Object masked(Map<String, Set<String>> secrets, String optionId, Object value) {
        return secrets.getOrDefault(optionId, Set.of()).contains(String.valueOf(value)) ? OfferingSecrets.MASK : value;
    }

    /** Default values the caller must not see, by option id: of all versions, as old orders belong to older ones. */
    private Map<String, Set<String>> hiddenDefaults(UUID serviceOfferingId) throws ServiceOfferingNotFoundException {
        if (this.writeGuard.maySeeSecrets(serviceOfferingId)) {
            return Map.of();
        }
        var defaults = new HashMap<String, Set<String>>();
        for (var version : this.serviceOfferingVersionHandler.getServiceOfferingVersionsOfServiceOffering(serviceOfferingId)) {
            version.getServiceOptionCategories().stream()
                    .flatMap(category -> category.getServiceOptions().stream())
                    .filter(OfferingSecrets::isPassword)
                    .filter(option -> option.getDefaultValue() != null)
                    .forEach((ServiceOption option) -> defaults.computeIfAbsent(option.getId(), id -> new HashSet<>())
                            .add(String.valueOf(option.getDefaultValue())));
        }
        return defaults;
    }
}
