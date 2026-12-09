package org.eclipse.slm.resource_management.features.device_integration.discovery.driver;

import tools.jackson.databind.json.JsonMapper;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import io.grpc.ManagedChannel;
import io.grpc.stub.StreamObserver;
import org.eclipse.slm.resource_management.features.device_integration.common.discovery.driver.DriverInfo;
import org.eclipse.slm.resource_management.features.device_integration.discovery.mapper.DataFormatUtil;
import org.eclipse.slm.resource_management.features.device_integration.discovery.mapper.JsonUtil;
import org.eclipse.slm.resource_management.features.device_integration.discovery.model.DiscoveredResource;
import org.eclipse.slm.resource_management.features.device_integration.discovery.model.DiscoveryJob;
import org.eclipse.slm.resource_management.features.device_integration.discovery.model.DiscoveryJobState;
import org.eclipse.slm.resource_management.features.device_integration.discovery.exceptions.DiscoveryResponseParsingFailed;
import org.eclipse.slm.resource_management.features.device_integration.discovery.persistence.DiscoveredResourceRepository;
import org.eclipse.slm.resource_management.features.device_integration.discovery.persistence.DiscoveryJobRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import siemens.industrialassethub.discover.v1.IahDiscover;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

public class DiscoverResponseStreamObserver implements StreamObserver<IahDiscover.DiscoverResponse> {

    private final static Logger LOG = LoggerFactory.getLogger(DiscoverResponseStreamObserver.class);

    private DiscoveryJob discoveryJob;

    private ObjectMapper objectMapper;

    private List<DiscoveredResource> discoveredResources = new ArrayList<>();

    private final DiscoveryJobRepository discoveryJobRepository;

    private final DiscoveredResourceRepository discoveredResourceRepository;

    private final DriverInfo driverInfo;

    private final ManagedChannel channel;

    private final List<DiscoveryJobListener> listeners = new ArrayList<>();

    public DiscoverResponseStreamObserver(DriverInfo driverInfo,
                                          DiscoveryJobRepository discoveryJobRepository,
                                          DiscoveredResourceRepository discoveredResourceRepository,
                                          ManagedChannel channel) {
        this.driverInfo = driverInfo;
        this.channel = channel;
        this.objectMapper = JsonMapper.builder().build();
        this.discoveryJobRepository = discoveryJobRepository;
        this.discoveredResourceRepository = discoveredResourceRepository;

        this.discoveryJob = new DiscoveryJob(this.driverInfo.getInstanceId());
        this.discoveryJob.setState(DiscoveryJobState.IN_PROGRESS);
        this.discoveryJobRepository.save(this.discoveryJob);
    }

    public DiscoveryJob getDiscoveryJob() {
        return discoveryJob;
    }

    @Override
    public void onNext(IahDiscover.DiscoverResponse discoverResponse) {
        LOG.debug("Received discovery response: {}", discoverResponse);

        for (var discoveredDevice : discoverResponse.getDevicesList()) {
            // Convert identifiers to JSON
            var jsonIdentifiers = new ArrayList<JsonNode>();
            for (var deviceIdentifier : discoveredDevice.getIdentifiersList()) {
                var json = DataFormatUtil.convertToJson(deviceIdentifier);

                var identifierName = deviceIdentifier.getClassifiers(0).getValue().replaceAll(DataFormatUtil.CLASSIFIER_PREFIX, "");
                if (identifierName.contains("/")) {
                    jsonIdentifiers.add(json);
                } else {
                    var identifierObjectNode = objectMapper.createObjectNode();
                    identifierObjectNode.set(identifierName, json);
                    jsonIdentifiers.add(identifierObjectNode);
                }
            }

            // Merge converted JSON identifiers into a single JSON object
            var deviceJson = objectMapper.createObjectNode();
            for (var jsonIdentifier : jsonIdentifiers) {
                if (jsonIdentifier.has("software_components")) {
                    String softwareComponentName = null;
                    String softwareComponentVersion = null;
                    if (jsonIdentifier.get("software_components").has("artifact")) {
                        softwareComponentName = jsonIdentifier.get("software_components").get("artifact").get("software_identifier").get("name").asString();
                        if (jsonIdentifier.get("software_components").get("artifact").get("software_identifier").has("version")) {
                            softwareComponentVersion = jsonIdentifier.get("software_components").get("artifact").get("software_identifier").get("version").asString();
                        }
                    }
                    else {
                        softwareComponentName = jsonIdentifier.get("software_components").get("software_identifier").get("name").asString();
                        softwareComponentVersion = jsonIdentifier.get("software_components").get("software_identifier").get("version").asString();
                    }

                    if (softwareComponentName != null && softwareComponentVersion != null) {
                        if (deviceJson.has("software_components")) {
                            var softwareComponents = (ObjectNode) deviceJson.get("software_components");
                            softwareComponents.put(softwareComponentName, softwareComponentVersion);
                        } else {
                            var softwareComponents = objectMapper.createObjectNode();
                            softwareComponents.put(softwareComponentName, softwareComponentVersion);
                            deviceJson.set("software_components", softwareComponents);
                        }
                    }
                }
                else {
                    deviceJson = (ObjectNode) JsonUtil.merge(deviceJson, jsonIdentifier);
                }
            }

            try {
                var discoveredResource = DataFormatUtil.convertFromJsonToDiscoveredResource(this.driverInfo, deviceJson);
                discoveredResources.add(discoveredResource);
            } catch (DiscoveryResponseParsingFailed e) {
                LOG.error("Failed to parse discovery response", e);
            }
        }

    }

    @Override
    public void onError(Throwable throwable) {
        LOG.error("Error during discovery", throwable);
        this.channel.shutdown();

        if (this.wasDeletedMeanwhile()) {
            return;
        }
        this.discoveryJob.setFinishDate(Calendar.getInstance().getTime());
        this.discoveryJob.setState(DiscoveryJobState.FAILED);
        this.discoveryJobRepository.save(this.discoveryJob);
    }

    @Override
    public void onCompleted() {
        try {
            LOG.info("Discovery completed: Found {} resources: {}", this.discoveredResources.size(),
                    objectMapper.writeValueAsString(this.discoveredResources));
        } catch (JacksonException e) {
            throw new RuntimeException(e);
        }
        this.channel.shutdown();

        if (this.wasDeletedMeanwhile()) {
            return;
        }
        for (var discoveredResource : this.discoveredResources) {
            discoveredResource.setDiscoveryJobId(this.discoveryJob.getId());
        }
        this.discoveredResourceRepository.saveAll(this.discoveredResources);

        this.discoveryJob.setFinishDate(Calendar.getInstance().getTime());
        this.discoveryJob.setState(DiscoveryJobState.COMPLETED);
        this.discoveryJobRepository.save(this.discoveryJob);

        for (var listener : listeners) {
            listener.onDiscoveryCompleted(this.discoveryJob, this.discoveredResources);
        }
    }

    /**
     * A running job can be deleted by the user (e.g. because the driver does not answer). Saving it afterwards would
     * bring it back, so the results of a deleted job are dropped.
     */
    private boolean wasDeletedMeanwhile() {
        if (this.discoveryJobRepository.existsById(this.discoveryJob.getId())) {
            return false;
        }
        LOG.info("Discovery job '{}' was deleted while running, dropping its results", this.discoveryJob.getId());
        return true;
    }

    public void addListener(DiscoveryJobListener discoveryJobListener) {
        this.listeners.add(discoveryJobListener);
    }
}
