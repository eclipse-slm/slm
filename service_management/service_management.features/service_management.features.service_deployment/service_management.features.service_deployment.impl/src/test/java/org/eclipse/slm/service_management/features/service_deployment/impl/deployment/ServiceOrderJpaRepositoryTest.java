package org.eclipse.slm.service_management.features.service_deployment.impl.deployment;

import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrder;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstanceEntity;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstanceJpaRepository;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrderResult;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.test.context.ActiveProfiles;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class ServiceOrderJpaRepositoryTest {

    /** Only the two entities and repositories of the query, the shared test application scans a narrower package. */
    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EntityScan(basePackageClasses = { ServiceOrder.class, ServiceInstanceEntity.class })
    @EnableJpaRepositories(basePackageClasses = { ServiceOrderJpaRepository.class, ServiceInstanceJpaRepository.class },
            excludeFilters = @org.springframework.context.annotation.ComponentScan.Filter(
                    type = org.springframework.context.annotation.FilterType.ASSIGNABLE_TYPE,
                    classes = org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstanceGroupJpaRepository.class))
    static class Config {}

    @Autowired ServiceOrderJpaRepository orders;
    @Autowired ServiceInstanceJpaRepository instances;

    private ServiceOrder order(UUID instanceId, UUID versionId, ServiceOrderResult result) {
        var order = new ServiceOrder();
        order.setServiceInstanceId(instanceId);
        order.setDeploymentCapabilityServiceId(UUID.randomUUID());
        order.setServiceOfferingVersionId(versionId);
        order.setServiceOrderResult(result);
        return orders.save(order);
    }

    @Test
    void versionIsOnlyInUseWhileTheInstanceOfASuccessfulOrderExists() {
        var instanceId = UUID.randomUUID();
        var versionId = UUID.randomUUID();
        instances.save(new ServiceInstanceEntity(instanceId));
        order(instanceId, versionId, ServiceOrderResult.SUCCESSFULL);

        assertThat(orders.existsOfExistingInstance(versionId, ServiceOrderResult.SUCCESSFULL)).isTrue();

        instances.deleteById(instanceId); // undeploy: the order stays as history
        assertThat(orders.existsByServiceOfferingVersionIdAndServiceOrderResult(versionId, ServiceOrderResult.SUCCESSFULL)).isTrue();
        assertThat(orders.existsOfExistingInstance(versionId, ServiceOrderResult.SUCCESSFULL)).isFalse();
    }

    @Test
    void failedOrderOfAnExistingInstanceDoesNotLockTheVersion() {
        var instanceId = UUID.randomUUID();
        var versionId = UUID.randomUUID();
        instances.save(new ServiceInstanceEntity(instanceId));
        order(instanceId, versionId, ServiceOrderResult.FAILED);

        assertThat(orders.existsOfExistingInstance(versionId, ServiceOrderResult.SUCCESSFULL)).isFalse();
    }
}
