package org.eclipse.slm.resource_management.features.capabilities;

import com.fasterxml.jackson.core.JsonProcessingException;
import org.eclipse.slm.awx.client.AwxClient;
import org.eclipse.slm.awx.client.AwxProjectUpdateFailedException;
import org.eclipse.slm.awx.model.*;

import org.eclipse.slm.common.consul.model.exceptions.ConsulLoginFailedException;
import org.eclipse.slm.resource_management.common.actions.ActionParameter;
import org.eclipse.slm.resource_management.common.exceptions.ResourceNotCreatedException;
import org.eclipse.slm.resource_management.common.exceptions.ResourceNotFoundException;
import org.eclipse.slm.resource_management.common.exceptions.ResourceRuntimeException;
import org.eclipse.slm.resource_management.common.ports.ICapabilitiesManager;
import org.eclipse.slm.resource_management.features.capabilities.clusters.MultiHostCapabilitiesConsulClient;
import org.eclipse.slm.resource_management.features.capabilities.exceptions.CapabilityNotFoundException;
import org.eclipse.slm.resource_management.features.capabilities.model.Capability;
import org.eclipse.slm.resource_management.features.capabilities.model.CapabilityFilter;
import org.eclipse.slm.resource_management.features.capabilities.model.CapabilityServiceDTO;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.AnsibleAction;
import org.eclipse.slm.resource_management.features.capabilities.model.CapabilityServiceMapper;
import org.eclipse.slm.resource_management.features.capabilities.persistence.CapabilitiesConsulClient;
import org.eclipse.slm.resource_management.features.capabilities.persistence.CapabilityJpaRepository;
import org.eclipse.slm.resource_management.features.capabilities.persistence.SingleHostCapabilitiesConsulClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

import javax.net.ssl.SSLException;
import java.util.*;
import java.util.function.Predicate;
import java.util.stream.Collectors;

@Component
public class CapabilitiesManager implements ICapabilitiesManager {
    private final static Logger LOG = LoggerFactory.getLogger(CapabilitiesManager.class);

    private final CapabilitiesConsulClient capabilitiesConsulClient;
    private final SingleHostCapabilitiesConsulClient singleHostCapabilitiesConsulClient;
    private final AwxClient awxClient;
    private final CapabilityJpaRepository capabilityJpaRepository;
    private final MultiHostCapabilitiesConsulClient multiHostCapabilitiesConsulClient;

    private final List<String> jobTemplateCredentialNames = List.of("Consul", "HashiCorp Vault", "Minio");

    @Value("${awx.default-execution-environment}")
    private String defaultExecutionEnvironment;

    @Autowired
    public CapabilitiesManager(
        CapabilitiesConsulClient capabilitiesConsulClient,
        SingleHostCapabilitiesConsulClient singleHostCapabilitiesConsulClient,
        MultiHostCapabilitiesConsulClient multiHostCapabilitiesConsulClient,
        AwxClient awxClient,
        CapabilityJpaRepository capabilityJpaRepository
    ) {
        this.singleHostCapabilitiesConsulClient = singleHostCapabilitiesConsulClient;
        this.multiHostCapabilitiesConsulClient = multiHostCapabilitiesConsulClient;
        this.capabilitiesConsulClient = capabilitiesConsulClient;
        this.awxClient = awxClient;
        this.capabilityJpaRepository = capabilityJpaRepository;
    }

    public List<Capability> getCapabilities() {
        return capabilityJpaRepository.findAll();
    }

    public List<Capability> getCapabilities(Optional<CapabilityFilter> capabilityFilter) {
        List<Capability> capabilitiesList = this.getCapabilities();

        if (capabilityFilter.isPresent()) {
            if (capabilityFilter.get().getCapabilityId() != null) {
                capabilitiesList = capabilitiesList.stream()
                        .filter(c -> c.getId().equals(capabilityFilter.get().getCapabilityId()))
                        .collect(Collectors.toList());
            }

            if (capabilityFilter.get().getCapabilityHostType() != null) {
                Predicate<Capability> filterCapabilities =
                        capabilityFilter.get().getCapabilityHostType().equals(CapabilityFilter.CapabilityHostType.SINGLE_HOST) ?
                                c -> c.getClusterMemberTypes().size() == 0 :
                                c -> c.getClusterMemberTypes().size() > 0;

                capabilitiesList = capabilitiesList
                        .stream()
                        .filter(filterCapabilities)
                        .collect(Collectors.toList());
            }
        }

        return capabilitiesList;
    }

    public Optional<Capability> getCapabilityByName(String name) {
        return getCapabilities().stream()
                .filter(c -> c.getName().equals(name)).findFirst();
    }

    public Capability getCapabilityByIdOrThrow(UUID capabilityId) {
        return getCapabilities().stream()
                .filter(c -> c.getId().equals(capabilityId)).findFirst()
                .orElseThrow(() -> new CapabilityNotFoundException(capabilityId));

    }

    public void addCapability(Capability capability)
            throws ConsulLoginFailedException, ResourceNotFoundException, IllegalAccessException, ResourceNotCreatedException, JsonProcessingException, ResourceRuntimeException {

        capability.getActions().forEach((capabilityActionType, capabilityAction) -> {
                    if (capabilityAction instanceof AnsibleAction ansibleCapabilityAction) {
                        try {
                            JobTemplate jobTemplate = awxClient.createJobTemplateAndAddExecuteRoleToDefaultTeam(
                                    ansibleCapabilityAction.getRepo(),
                                    ansibleCapabilityAction.getRef(),
                                    ansibleCapabilityAction.getPlaybook(),
                                    this.jobTemplateCredentialNames,
                                    defaultExecutionEnvironment);

                            List<SurveyItem> params = toSurveyItems(ansibleCapabilityAction.getParameter());
                            if(params != null) {
                                awxClient.createSurvey(
                                        jobTemplate.getId(),
                                        new Survey(
                                            "Survey",
                                        "Survey for "+jobTemplate.getName(),
                                                params
                                        )
                                );
                                awxClient.enableSurvey(jobTemplate.getId());
                            }
                        } catch (AwxProjectUpdateFailedException | SSLException | JsonProcessingException e) {
                            LOG.error("Failed to clone AWX Project from " + ansibleCapabilityAction.getRepo() + " - " + ansibleCapabilityAction.getRef());
                        }
                    }
                });

        capabilityJpaRepository.save(capability);
    }

    // Temporary bridge until the AWX registration is removed (plan 2, task 6).
    private static List<SurveyItem> toSurveyItems(List<ActionParameter> parameters) {
        if (parameters == null) {
            return null;
        }
        return parameters.stream()
                .map(p -> new SurveyItem(SurveyItemType.valueOf(p.getType().name()), p.getQuestionName(),
                        p.getQuestionDescription(), p.getVariable(), p.getChoices(), p.getMin(), p.getMax(),
                        p.getRequired(), p.getDefault()))
                .toList();
    }

    public boolean deleteCapability(UUID capabilityId) throws ConsulLoginFailedException {
        var capabilityOptional = this.capabilityJpaRepository.findById(capabilityId);
        if (capabilityOptional.isPresent()) {
            deleteCapability(capabilityOptional.get());
            return true;
        }
        else {
            return false;
        }
    }

    private void deleteCapability(Capability capability)
            throws ConsulLoginFailedException {
        this.singleHostCapabilitiesConsulClient.removeCapabilityServiceFromAllConsulNodes(
                
                capability
        );
        this.capabilityJpaRepository.delete(capability);

        capability.getActions().forEach((capabilityActionType, capabilityAction) -> {
            if (capabilityAction instanceof AnsibleAction awxCapabilityAction) {
                awxClient.deleteJobTemplate(
                        awxCapabilityAction.getRepo(),
                        awxCapabilityAction.getRef(),
                        awxCapabilityAction.getPlaybook()
                );

                awxClient.deleteProject(
                    awxCapabilityAction.getRepo(),
                    awxCapabilityAction.getRef()
                );
            }
        });
        LOG.info("Capability with id '" + capability.getId()  + "' deleted");
    }

    public List<CapabilityServiceDTO> getAllCapabilityServices(JwtAuthenticationToken jwtAuthenticationToken) throws ResourceNotFoundException {
        try {
            var capabilityServicesOfResource = this.capabilitiesConsulClient.getCapabilityServices();
            var dtos = CapabilityServiceMapper.INSTANCE.toDtoList(capabilityServicesOfResource);

            return dtos;
        }
        catch (Exception e) {
            LOG.error("Failed to get all capability services: " + e);
            return List.of();
        }
    }

    public List<CapabilityServiceDTO> getCapabilityServicesOfResource(UUID resourceId) throws ResourceNotFoundException {
        try {
            var capabilityServicesOfResource = this.capabilitiesConsulClient.getCapabilityServicesOfResource(resourceId);
            var dtos = CapabilityServiceMapper.INSTANCE.toDtoList(capabilityServicesOfResource);

            return dtos;
        }
        catch (Exception e) {
            LOG.error("Failed to get capability services of resource: " + resourceId, e);
            return List.of();
        }
    }

    public boolean isCapabilityInstalledOnResource(UUID resourceId, UUID capabilityId) {
        var capabilityServicesOfResource = this.getCapabilityServicesOfResource(resourceId);
        var capabilityOptional = capabilityServicesOfResource.stream()
                .filter(cs -> cs.getCapabilityId().equals(capabilityId))
                .findAny();

        return capabilityOptional.isPresent();
    }

    //region ICapabilitiesService
    @Override
    public List<UUID> getCapabilityServiceIdsOfResource(UUID resourceId) throws ResourceNotFoundException {
        var capabilityServiceIds = this.getCapabilityServicesOfResource(resourceId)
                .stream()
                .map(CapabilityServiceDTO::getId)
                .toList();

        return capabilityServiceIds;
    }

    @Override
    public boolean isResourceClusterMember(UUID resourceId) throws ResourceNotFoundException {
        try {
            var multihostCapabilities = this.multiHostCapabilitiesConsulClient.getMultiHostCapabilityServicesOfResource( resourceId);

            return multihostCapabilities.size() > 0;

        } catch (ConsulLoginFailedException e) {
            throw new RuntimeException(e);
        }
    }
    //endregion ICapabilitiesService
}
