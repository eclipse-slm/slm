package org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions;

import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

@Configuration
//@ComponentScan(basePackages = {
//        "org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions"
//})
@EntityScan(
        basePackages = {
                "org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions",
                "org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings",
                "org.eclipse.slm.service_management.features.service_offerings.api.servicecategories",
                "org.eclipse.slm.service_management.features.service_offerings.api.servicevendors"
        })
@EnableJpaRepositories(
        basePackages = {
                "org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions"
        })
public class ServiceOfferingVersionJpaRepositoryTestConfig {
}
