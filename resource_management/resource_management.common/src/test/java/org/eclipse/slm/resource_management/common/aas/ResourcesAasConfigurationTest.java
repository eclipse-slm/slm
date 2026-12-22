package org.eclipse.slm.resource_management.common.aas;

import org.eclipse.slm.aas.clients.shellregistry.AasRegistryClientFactory;
import org.eclipse.slm.aas.clients.shellrepository.AasRepositoryClientFactory;
import org.eclipse.slm.aas.clients.submodelregistry.SubmodelRegistryClientFactory;
import org.eclipse.slm.aas.server.remote.RegistrySynchronizer;
import org.eclipse.slm.aas.server.remote.RemoteSubmodelProvider;
import org.eclipse.slm.resource_management.common.aas.submodels.location.LocationSubmodelProvider;
import org.eclipse.slm.resource_management.common.aas.submodels.deviceinfo.DeviceInfoSubmodelProvider;
import org.eclipse.slm.resource_management.common.resource_types.aas.shells.ResourceTypesShellProvider;
import org.eclipse.slm.resource_management.common.resource_types.aas.submodels.ResourceTypeSubmodelProvider;
import org.eclipse.slm.resource_management.common.resources.ResourceJpaRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.net.URI;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;

/**
 * The configuration defines two AasEndpoint beans. The classes are compiled without parameter names, so every bean
 * method that takes one of them must name it with a qualifier, or the context does not start.
 */
class ResourcesAasConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(ResourcesAasConfiguration.class)
            .withBean(ResourceShellProvider.class, () -> mock(ResourceShellProvider.class))
            .withBean(DeviceInfoSubmodelProvider.class, () -> mock(DeviceInfoSubmodelProvider.class))
            .withBean(org.eclipse.slm.resource_management.common.aas.submodels.aid.AidSubmodelProvider.class,
                    () -> mock(org.eclipse.slm.resource_management.common.aas.submodels.aid.AidSubmodelProvider.class))
            .withBean(LocationSubmodelProvider.class, () -> mock(LocationSubmodelProvider.class))
            .withBean(ResourceTypesShellProvider.class, () -> mock(ResourceTypesShellProvider.class))
            .withBean(ResourceTypeSubmodelProvider.class, () -> mock(ResourceTypeSubmodelProvider.class))
            .withBean(AasRegistryClientFactory.class, () -> mock(AasRegistryClientFactory.class, RETURNS_DEEP_STUBS))
            .withBean(AasRepositoryClientFactory.class, () -> mock(AasRepositoryClientFactory.class, RETURNS_DEEP_STUBS))
            .withBean(SubmodelRegistryClientFactory.class, () -> mock(SubmodelRegistryClientFactory.class, RETURNS_DEEP_STUBS))
            .withBean(ResourceJpaRepository.class, () -> mock(ResourceJpaRepository.class))
            .withPropertyValues("deployment.url=http://resource-management:9010/resource-management");

    @Test
    void createsTheRegistrationOfTheResourceTypes() {
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(RegistrySynchronizer.class);
        });
    }

    /** The services of the stack register their submodels under the external host name of the SLM. */
    @Test
    void trustsTheHostOfTheExternalUrl() {
        var hosts = ResourcesAasConfiguration.withHostOf(URI.create("https://slm.example:443/resource-management"),
                new String[] {"aas-environment", "resource-self-description-service"});

        assertThat(hosts).containsExactly("aas-environment", "resource-self-description-service", "slm.example");
    }

    /** The remote reads time out well below the 30 s of the database pool, also with configured values. */
    @Test
    void remoteSubmodelsTimeOutFast() {
        contextRunner.withPropertyValues("slm.aas.remote.connect-timeout=2s", "slm.aas.remote.read-timeout=5s")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(RemoteSubmodelProvider.class);
                });

        var config = ResourcesAasConfiguration.remoteClientConfig(Duration.ofSeconds(3), Duration.ofSeconds(10));
        assertThat(config.connectTimeout()).isEqualTo(Duration.ofSeconds(3));
        assertThat(config.readTimeout()).isEqualTo(Duration.ofSeconds(10));
        assertThat(config.auth()).isNull();
    }
}
