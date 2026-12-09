package org.eclipse.slm.resource_management.features.device_integration.discovery;

import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.resource_management.common.aas.submodels.digitalnameplate.DigitalNameplateV3;
import org.eclipse.slm.resource_management.common.exceptions.ResourceDefinitionException;
import org.eclipse.slm.resource_management.common.exceptions.ResourceNotFoundException;
import org.eclipse.slm.resource_management.common.exceptions.ResourceRuntimeException;
import org.eclipse.slm.resource_management.common.resources.ResourcesManager;
import org.eclipse.slm.resource_management.features.device_integration.common.discovery.driver.DriverRegistryClient;
import org.eclipse.slm.resource_management.features.device_integration.common.discovery.exceptions.DriverNotFoundException;
import org.eclipse.slm.resource_management.features.device_integration.discovery.driver.DiscoveryDriverClientFactory;
import org.eclipse.slm.resource_management.features.device_integration.discovery.driver.DiscoveryJobListener;
import org.eclipse.slm.resource_management.features.device_integration.discovery.dto.DiscoveredResourceDTO;
import org.eclipse.slm.resource_management.features.device_integration.discovery.dto.DiscoveryJobDTO;
import org.eclipse.slm.resource_management.features.device_integration.discovery.exceptions.DiscoveredResourceNotFoundException;
import org.eclipse.slm.resource_management.features.device_integration.discovery.exceptions.DiscoveryJobNotFoundException;
import org.eclipse.slm.resource_management.features.device_integration.discovery.mapper.DiscoveredResourceMapper;
import org.eclipse.slm.resource_management.features.device_integration.discovery.mapper.DiscoveryJobToDiscoveryJobDTOMapper;
import org.eclipse.slm.resource_management.features.device_integration.discovery.messaging.DiscoveryJobEventType;
import org.eclipse.slm.resource_management.features.device_integration.discovery.model.DiscoveredResource;
import org.eclipse.slm.resource_management.features.device_integration.discovery.model.DiscoveryJob;
import org.eclipse.slm.resource_management.features.device_integration.discovery.model.DiscoveryJobState;
import org.eclipse.slm.resource_management.features.device_integration.discovery.model.DiscoveryRequest;
import org.eclipse.slm.resource_management.features.device_integration.discovery.model.IgnoredDiscoveredResource;
import org.eclipse.slm.resource_management.features.device_integration.discovery.persistence.DiscoveredResourceRepository;
import org.eclipse.slm.resource_management.features.device_integration.discovery.persistence.DiscoveryJobRepository;
import org.eclipse.slm.resource_management.features.device_integration.discovery.persistence.IgnoredDiscoveredResourceRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.function.Predicate;
import java.util.stream.Collectors;

@Component
public class DiscoveryService implements DiscoveryJobListener {

    private final static Logger LOG = LoggerFactory.getLogger(DiscoveryService.class);

    private final DiscoveryJobRepository discoveryJobRepository;

    private final DiscoveredResourceRepository discoveredResourceRepository;

    private final IgnoredDiscoveredResourceRepository ignoredDiscoveredResourceRepository;

    private final DriverRegistryClient driverRegistryClient;

    private final DiscoveryDriverClientFactory discoveryDriverClientFactory;

    private final DiscoveryEventMessageSender discoveryEventMessageSender;

    private final ResourcesManager resourcesManager;

    public DiscoveryService(DiscoveryJobRepository discoveryJobRepository,
                            DiscoveredResourceRepository discoveredResourceRepository,
                            IgnoredDiscoveredResourceRepository ignoredDiscoveredResourceRepository,
                            DriverRegistryClient driverRegistryClient,
                            DiscoveryDriverClientFactory discoveryDriverClientFactory,
                            DiscoveryEventMessageSender discoveryEventMessageSender,
                            ResourcesManager resourcesManager) {
        this.discoveryJobRepository = discoveryJobRepository;
        this.discoveredResourceRepository = discoveredResourceRepository;
        this.ignoredDiscoveredResourceRepository = ignoredDiscoveredResourceRepository;
        this.driverRegistryClient = driverRegistryClient;
        this.discoveryDriverClientFactory = discoveryDriverClientFactory;
        this.discoveryEventMessageSender = discoveryEventMessageSender;
        this.resourcesManager = resourcesManager;
    }

    public UUID discover(JwtAuthenticationToken jwtAuthenticationToken, String driverId, DiscoveryRequest discoveryRequest)
            throws DriverNotFoundException {
        var driverInfo = this.driverRegistryClient.getRegisteredDriver(driverId);
        var driverClient = this.discoveryDriverClientFactory.createDriverClient(driverInfo);
        var discoveryJob = driverClient.discover(this, discoveryRequest);

        return discoveryJob.getId();
    }

    //region Jobs
    public List<DiscoveryJobDTO> getDiscoveryJobs() {
        var discoveryJobs = this.discoveryJobRepository.findAll();
        var resultsByJobId = this.discoveredResourceRepository.findAll().stream()
                .collect(Collectors.groupingBy(DiscoveredResource::getDiscoveryJobId));

        return discoveryJobs.stream()
                .map(job -> DiscoveryJobToDiscoveryJobDTOMapper.toDto(job,
                        resultsByJobId.getOrDefault(job.getId(), List.of())))
                .toList();
    }

    public DiscoveryJobDTO getDiscoveryJob(UUID discoveryJobId) throws DiscoveryJobNotFoundException {
        var discoveryJob = this.discoveryJobRepository.findById(discoveryJobId)
                .orElseThrow(() -> new DiscoveryJobNotFoundException(discoveryJobId));

        return DiscoveryJobToDiscoveryJobDTOMapper.toDto(discoveryJob,
                this.discoveredResourceRepository.findByDiscoveryJobId(discoveryJobId));
    }

    /**
     * Deletes the job and its results. A running job may be deleted as well (e.g. if the driver does not answer), the
     * results it delivers later are dropped.
     */
    @Transactional
    public void deleteDiscoveryJob(UUID discoveryJobId) throws DiscoveryJobNotFoundException {
        var discoveryJob = this.discoveryJobRepository.findById(discoveryJobId)
                .orElseThrow(() -> new DiscoveryJobNotFoundException(discoveryJobId));

        this.discoveredResourceRepository.deleteByDiscoveryJobId(discoveryJobId);
        this.discoveryJobRepository.delete(discoveryJob);
    }
    //endregion

    //region Inbox
    public Collection<DiscoveredResourceDTO> getDiscoveredResources(JwtAuthenticationToken jwtAuthenticationToken,
                                                                    boolean removeDuplicate,
                                                                    boolean onlyLatestJobs,
                                                                    boolean includeIgnored,
                                                                    boolean includeOnboarded) {
        var discoveryJobs = this.discoveryJobRepository.findAll();
        if (onlyLatestJobs) {
            discoveryJobs = latestCompletedJobPerDriver(discoveryJobs);
        }
        var jobsById = discoveryJobs.stream().collect(Collectors.toMap(DiscoveryJob::getId, job -> job));

        // Newest job first, so that the de-duplication keeps the most recent result of a device
        var results = new ArrayList<>(this.discoveredResourceRepository.findByDiscoveryJobIdIn(jobsById.keySet()));
        Comparator<DiscoveredResource> byJobStartDate = Comparator.comparing(
                result -> startDateOf(jobsById.get(result.getDiscoveryJobId())));
        results.sort(byJobStartDate.reversed());

        if (removeDuplicate) {
            var seenResourceIds = new HashSet<UUID>();
            results.removeIf(result -> !seenResourceIds.add(result.getResourceId()));
        }

        var ignoredResourceIds = this.ignoredDiscoveredResourceRepository.findAll().stream()
                .map(IgnoredDiscoveredResource::getResourceId)
                .collect(Collectors.toSet());
        var onboarded = this.onboardedCheck(jwtAuthenticationToken);

        var discoveredResourceDTOs = new ArrayList<DiscoveredResourceDTO>();
        for (var result : results) {
            var dto = DiscoveredResourceMapper.INSTANCE.toDto(result);
            dto.setIgnored(ignoredResourceIds.contains(result.getResourceId()));
            dto.setOnboarded(onboarded.test(result.getResourceId()));

            if ((includeOnboarded || !dto.isOnboarded()) && (includeIgnored || !dto.isIgnored())) {
                discoveredResourceDTOs.add(dto);
            }
        }

        return discoveredResourceDTOs;
    }

    /**
     * Latest completed job of each driver. A job that is still running or has failed has no (complete) results and
     * would empty the inbox of its driver.
     */
    private static List<DiscoveryJob> latestCompletedJobPerDriver(List<DiscoveryJob> discoveryJobs) {
        return discoveryJobs.stream()
                .filter(job -> job.getState() == DiscoveryJobState.COMPLETED)
                .collect(Collectors.groupingBy(job -> Objects.requireNonNullElse(job.getDriverId(), ""),
                        Collectors.maxBy(Comparator.comparing(DiscoveryService::startDateOf))))
                .values().stream()
                .flatMap(Optional::stream)
                .toList();
    }

    private static Date startDateOf(DiscoveryJob discoveryJob) {
        return discoveryJob == null || discoveryJob.getStartDate() == null ? new Date(0) : discoveryJob.getStartDate();
    }

    /** Whether a resource with the id exists already, looked up once per resource id. */
    private Predicate<UUID> onboardedCheck(JwtAuthenticationToken jwtAuthenticationToken) {
        var cache = new HashMap<UUID, Boolean>();
        var userContext = new UserContext[1];

        return resourceId -> cache.computeIfAbsent(resourceId, id -> {
            try {
                if (userContext[0] == null) {
                    userContext[0] = UserContext.fromJwt(jwtAuthenticationToken);
                }
                return this.resourcesManager.getResourceByIdOrThrow(id, userContext[0]) != null;
            } catch (ResourceNotFoundException e) {
                return false;
            } catch (Exception e) {
                LOG.error("Failed to get resource with id {} to check if it is onboarded", id, e);
                return false;
            }
        });
    }

    public void onboard(String resultId, String fullPathUserGroupId)
            throws DiscoveredResourceNotFoundException, ResourceRuntimeException, ResourceDefinitionException {
        var discoveredResource = this.getResult(resultId);
        var discoveryJob = this.discoveryJobRepository.findById(discoveredResource.getDiscoveryJobId())
                .orElseThrow(() -> new DiscoveredResourceNotFoundException(resultId));

        var digitalNameplateV3 = new DigitalNameplateV3.Builder(
                discoveredResource.getAssetId(),
                discoveredResource.getManufacturerName(),
                discoveredResource.getProductName(),
                "N/A"
        );
        digitalNameplateV3.firmwareVersion(discoveredResource.getFirmwareVersion());

        resourcesManager.createResource(
                discoveredResource.getResourceId(),
                discoveredResource.getAssetId(),
                discoveredResource.getIpAddress(),
                discoveredResource.getIpAddress(),
                discoveredResource.getFirmwareVersion(),
                discoveryJob.getDriverId(),
                digitalNameplateV3.build(),
                fullPathUserGroupId
        );

        resourcesManager.setConnectionParametersOfResource(discoveredResource.getResourceId(),
                discoveredResource.getConnectionParameters());
    }

    /**
     * Hides (or shows again) the devices of the results. Applies to the devices, i.e. to their results in all jobs,
     * including jobs that run later. Unknown result ids are skipped.
     *
     * @return the number of devices whose state was set
     */
    @Transactional
    public int ignore(Collection<String> resultIds, boolean ignored) {
        var resourceIds = this.resourceIdsOfResults(resultIds);

        if (ignored) {
            var alreadyIgnored = this.ignoredDiscoveredResourceRepository.findAllById(resourceIds).stream()
                    .map(IgnoredDiscoveredResource::getResourceId)
                    .collect(Collectors.toSet());
            this.ignoredDiscoveredResourceRepository.saveAll(resourceIds.stream()
                    .filter(resourceId -> !alreadyIgnored.contains(resourceId))
                    .map(IgnoredDiscoveredResource::new)
                    .toList());
        } else {
            this.ignoredDiscoveredResourceRepository.deleteAllById(resourceIds);
        }
        return resourceIds.size();
    }

    /**
     * Deletes discovery results. With allOccurrences the devices of the results are removed from the results of all
     * jobs, otherwise only the given results. Unknown result ids are skipped. Whether a device is ignored is kept, so
     * an ignored device stays hidden when it is discovered again.
     *
     * @return the number of deleted results
     */
    @Transactional
    public int deleteDiscoveredResources(Collection<String> resultIds, boolean allOccurrences) {
        var parsedResultIds = resultIds.stream()
                .map(DiscoveryService::parseResultId)
                .flatMap(Optional::stream)
                .collect(Collectors.toSet());
        if (parsedResultIds.isEmpty()) {
            return 0;
        }

        if (allOccurrences) {
            var resourceIds = this.resourceIdsOfResults(resultIds);
            var deleted = resourceIds.isEmpty() ? 0 : this.discoveredResourceRepository.deleteByResourceIdIn(resourceIds);
            // Results without resource id can only be deleted by their own id
            return deleted + this.discoveredResourceRepository.deleteByResultIdIn(parsedResultIds);
        } else {
            return this.discoveredResourceRepository.deleteByResultIdIn(parsedResultIds);
        }
    }

    private Set<UUID> resourceIdsOfResults(Collection<String> resultIds) {
        var parsedResultIds = resultIds.stream()
                .map(DiscoveryService::parseResultId)
                .flatMap(Optional::stream)
                .collect(Collectors.toSet());
        return this.discoveredResourceRepository.findAllById(parsedResultIds).stream()
                .map(DiscoveredResource::getResourceId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
    }

    private DiscoveredResource getResult(String resultId) throws DiscoveredResourceNotFoundException {
        return parseResultId(resultId)
                .flatMap(this.discoveredResourceRepository::findById)
                .orElseThrow(() -> new DiscoveredResourceNotFoundException(resultId));
    }

    private static Optional<UUID> parseResultId(String resultId) {
        try {
            return Optional.of(UUID.fromString(resultId));
        } catch (IllegalArgumentException | NullPointerException e) {
            return Optional.empty();
        }
    }
    //endregion

    @Override
    public void onDiscoveryCompleted(DiscoveryJob completedDiscoveryJob, List<DiscoveredResource> discoveryResult) {
        this.discoveryEventMessageSender.sendMessage(completedDiscoveryJob, discoveryResult, DiscoveryJobEventType.CHANGED);
    }
}
