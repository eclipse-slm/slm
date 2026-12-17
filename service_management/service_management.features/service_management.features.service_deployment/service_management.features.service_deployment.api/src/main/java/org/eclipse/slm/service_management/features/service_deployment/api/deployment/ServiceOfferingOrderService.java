package org.eclipse.slm.service_management.features.service_deployment.api.deployment;

import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedServiceJob;
import java.util.Optional;

import tools.jackson.core.JacksonException;
import org.eclipse.slm.resource_management.common.model.MatchingResourceDTO;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOptionNotFoundException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.InvalidServiceOfferingDefinitionException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.ServiceOfferingNotFoundException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.ServiceOfferingVersionNotFoundException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import javax.net.ssl.SSLException;
import java.util.List;
import java.util.UUID;

public interface ServiceOfferingOrderService {

    /**
     * Orders the version; the deployment job runs right away, or waits for the production window of the target
     * resource.
     *
     * @return the waiting job, or empty if the deployment job was started
     */
    Optional<GatedServiceJob> orderServiceOfferingById(UUID serviceOfferingId, UUID serviceOfferingVersionId,
                                  ServiceOrder serviceOrder,
                                  JwtAuthenticationToken jwtAuthenticationToken)
            throws SSLException, JacksonException, ServiceOptionNotFoundException,
            ServiceOfferingNotFoundException, ServiceOfferingVersionNotFoundException,
            InvalidServiceOfferingDefinitionException, CapabilityServiceNotFoundException;

    List<MatchingResourceDTO> getCapabilityServicesMatchingServiceRequirements(UUID serviceOfferingId,
                                                                               UUID serviceOfferingVersionId,
                                                                               JwtAuthenticationToken jwtAuthenticationToken)
            throws SSLException, ServiceOfferingNotFoundException, ServiceOfferingVersionNotFoundException;
}

