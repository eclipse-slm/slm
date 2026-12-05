package org.eclipse.slm.service_management.features.service_offerings.impl.aas;

import org.eclipse.slm.aas.core.version.ApiVersion;
import org.eclipse.slm.aas.server.core.provider.RequestContext;
import org.eclipse.slm.service_management.features.service_offerings.impl.requirements.RequirementsSubmodelProvider;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions.ServiceOfferingVersionJpaRepository;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ServiceOfferingVersionSubmodelProvidersTest {

    private final ServiceOfferingVersionJpaRepository repository = mock(ServiceOfferingVersionJpaRepository.class);

    private final RequestContext ctx = RequestContext.of(ApiVersion.V3_0);

    @Test
    void providersClaimOnlyTheirOwnPrefixAndValidKeys() {
        var id = UUID.randomUUID();
        var softwareNameplate = new SoftwareNameplateSubmodelProvider(repository);
        var requirements = new RequirementsSubmodelProvider(repository);

        assertThat(softwareNameplate.handles("SoftwareNameplate-" + id)).isTrue();
        assertThat(softwareNameplate.handles("Requirements-" + id)).isFalse();
        assertThat(softwareNameplate.handles("SoftwareNameplate-not-a-uuid")).isFalse();
        assertThat(requirements.handles("Requirements-" + id)).isTrue();
        assertThat(requirements.handles("SoftwareNameplate-" + id)).isFalse();
    }

    @Test
    void unknownVersionIsNotFound() {
        var id = UUID.randomUUID();
        when(repository.findById(any())).thenReturn(Optional.empty());

        assertThat(new SoftwareNameplateSubmodelProvider(repository).getSubmodel("SoftwareNameplate-" + id, ctx)).isEmpty();
        assertThat(new RequirementsSubmodelProvider(repository).getSubmodel("Requirements-" + id, ctx)).isEmpty();
    }
}
