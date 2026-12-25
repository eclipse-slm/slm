package org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions;

import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.MaskedSecretWithoutValueException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.OfferingSecrets;
import org.eclipse.slm.service_management.features.service_offerings.api.servicevendors.exceptions.ServiceVendorAccessDenied;
import org.eclipse.slm.service_management.features.service_deployment.api.deploymentdefinitions.dockercompose.DockerComposeFileParser;
import org.eclipse.slm.service_management.features.service_deployment.api.deploymentdefinitions.dockercompose.InvalidDockerComposeFileException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.docker.compose.DockerComposeDeploymentDefinition;
import org.apache.commons.io.FilenameUtils;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersionContentHash;
import org.eclipse.slm.common.minio.client.MinioClient;
import org.eclipse.slm.common.minio.model.exceptions.*;
import org.eclipse.slm.common.model.DeploymentType;
import org.eclipse.slm.common.utils.objectmapper.ObjectMapperUtils;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersionEvent;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferings.ServiceOfferingFile;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferings.ServiceOfferingGitUpdater;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferings.ServiceOfferingGitUpdaterListener;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferings.ServiceOfferingHandler;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceOffering;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceOfferingCreateOrUpdateRequest;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersion;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersionDTOApi;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.codesys.CodesysDeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.ServiceOfferingNotFoundException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.ServiceOfferingVersionCreateException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.ServiceOfferingVersionNotFoundException;
import org.eclipse.slm.service_management.features.service_offerings.api.servicevendors.exceptions.ServiceVendorNotFoundException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.BillOfMaterialsNotFoundException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.InvalidServiceOfferingVersionDependencyException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.dependencies.ServiceOfferingVersionDependency;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.dependencies.VersionRange;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.InvalidBillOfMaterialsException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersionBillOfMaterials;
import org.eclipse.slm.service_management.features.service_offerings.impl.bom.BillOfMaterialsSummaryCache;
import org.eclipse.slm.service_management.features.service_offerings.impl.bom.CycloneDxBom;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferings.ServiceOfferingJpaRepository;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferings.ServiceOfferingGitRepositoryJpaRepository;
import org.eclipse.slm.service_management.features.service_offerings.api.servicecategories.ServiceCategoryNotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceRequirement;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.util.unit.DataSize;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import jakarta.annotation.PostConstruct;
import java.io.IOException;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.FileArtifactDeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.filearchive.FileArchiveDeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersionUsage;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Component
public class ServiceOfferingVersionHandler implements ServiceOfferingGitUpdaterListener {

    private static final Logger LOG = LoggerFactory.getLogger(ServiceOfferingVersionHandler.class);

    private final ApplicationEventPublisher publisher;
    private final ServiceOfferingVersionJpaRepository serviceOfferingVersionJpaRepository;

    private final ServiceOfferingHandler serviceOfferingHandler;

    private final ServiceOfferingGitUpdater serviceOfferingGitUpdater;

    private final ServiceOfferingGitRepositoryJpaRepository serviceOfferingGitRepositoryJpaRepository;

    private final MinioClient minioClient;

    /** Bucket of the uploaded files of service offering versions. */
    public static final String BUCKET_NAME = "slm";

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private List<ServiceOfferingVersionUsage> versionUsages = new ArrayList<>();

    @org.springframework.beans.factory.annotation.Value("${slm.service-management.file-archive.max-size:200MB}")
    private org.springframework.util.unit.DataSize maxFileSize = org.springframework.util.unit.DataSize.ofMegabytes(200);
    private final ServiceOfferingVersionBillOfMaterialsJpaRepository billOfMaterialsJpaRepository;

    private final ServiceOfferingJpaRepository serviceOfferingJpaRepository;

    private final BillOfMaterialsSummaryCache billOfMaterialsSummaryCache;

    /** Largest bill of materials accepted, in bytes (UTF-8) */
    private final long billOfMaterialsMaxSize;

    /** Serializes the writes that can change the latest version of an offering (dependency cycle check) */
    private final Object dependencyLock = new Object();

    public ServiceOfferingVersionHandler(ServiceOfferingVersionJpaRepository serviceOfferingVersionJpaRepository,
                                         ServiceOfferingHandler serviceOfferingHandler,
                                         ServiceOfferingGitUpdater serviceOfferingGitUpdater,
                                         ServiceOfferingGitRepositoryJpaRepository serviceOfferingGitRepositoryJpaRepository,
                                         ApplicationEventPublisher publisher,
                                         MinioClient minioClient,
                                         ServiceOfferingVersionBillOfMaterialsJpaRepository billOfMaterialsJpaRepository,
                                         ServiceOfferingJpaRepository serviceOfferingJpaRepository,
                                         BillOfMaterialsSummaryCache billOfMaterialsSummaryCache,
                                         @Value("${service-management.bill-of-materials.max-size:5MB}") String billOfMaterialsMaxSize) {
        this.serviceOfferingVersionJpaRepository = serviceOfferingVersionJpaRepository;
        this.serviceOfferingHandler = serviceOfferingHandler;
        this.serviceOfferingGitUpdater = serviceOfferingGitUpdater;
        this.serviceOfferingGitRepositoryJpaRepository = serviceOfferingGitRepositoryJpaRepository;
        this.serviceOfferingGitUpdater.setServiceOfferingGitUpdaterListener(this);
        this.publisher = publisher;
        this.minioClient = minioClient;
        this.billOfMaterialsJpaRepository = billOfMaterialsJpaRepository;
        this.serviceOfferingJpaRepository = serviceOfferingJpaRepository;
        this.billOfMaterialsSummaryCache = billOfMaterialsSummaryCache;
        this.billOfMaterialsMaxSize = DataSize.parse(billOfMaterialsMaxSize).toBytes();
    }

    @PostConstruct
    public void init() throws ServiceOfferingVersionCreateException, ServiceOfferingNotFoundException, ServiceVendorNotFoundException, ServiceCategoryNotFoundException, ServiceOfferingVersionNotFoundException {
        var serviceOfferingGitRepos = this.serviceOfferingGitRepositoryJpaRepository.findAll();
        for (var serviceOfferingGitRepo : serviceOfferingGitRepos) {
            this.serviceOfferingGitUpdater.initServiceOfferingFromGitRepo(serviceOfferingGitRepo);
        }
    }

    public List<ServiceOfferingVersion> getServiceOfferingVersionsOfServiceOffering(UUID serviceOfferingId)
            throws ServiceOfferingNotFoundException {
        // Check if service offering exists
        var serviceOffering = this.serviceOfferingHandler.getServiceOfferingById(serviceOfferingId);

        var serviceOfferingVersions = this.serviceOfferingVersionJpaRepository
                .findByServiceOfferingId(serviceOffering.getId());

        return serviceOfferingVersions;
    }

    public ServiceOfferingVersion getServiceOfferingVersionById(UUID serviceOfferingId,
                                                                          UUID serviceOfferingVersionId)
            throws ServiceOfferingNotFoundException, ServiceOfferingVersionNotFoundException {
        // Check if service offering exists
        var serviceOffering = this.serviceOfferingHandler.getServiceOfferingById(serviceOfferingId);

        var serviceOfferingVersionOptional = this.serviceOfferingVersionJpaRepository
                .findById(serviceOfferingVersionId);

        // A version is only found under the service offering it belongs to
        if (serviceOfferingVersionOptional.isPresent()
                && serviceOffering.getId().equals(serviceOfferingVersionOptional.get().getServiceOffering().getId())) {
            return serviceOfferingVersionOptional.get();
        }
        else {
            throw new ServiceOfferingVersionNotFoundException(serviceOfferingVersionId);
        }
    }

    private boolean isInUse(UUID serviceOfferingVersionId) {
        return this.versionUsages.stream().anyMatch(usage -> usage.isInUse(serviceOfferingVersionId));
    }

    private void assertNotInUse(UUID serviceOfferingVersionId, String what) {
        if (this.isInUse(serviceOfferingVersionId)) {
            throw new ServiceOfferingVersionLockedException(serviceOfferingVersionId, what);
        }
    }

    public void updateServiceRequirements(UUID serviceOfferingId, UUID serviceOfferingVersionId,
                                          List<ServiceRequirement> serviceRequirements)
            throws ServiceOfferingNotFoundException, ServiceOfferingVersionNotFoundException {
        var serviceOfferingVersion = this.getServiceOfferingVersionById(serviceOfferingId, serviceOfferingVersionId);
        if (this.isInUse(serviceOfferingVersionId)
                && !serviceRequirements.equals(serviceOfferingVersion.getServiceRequirements())) {
            throw new ServiceOfferingVersionLockedException(serviceOfferingVersionId, "its requirements cannot be changed");
        }
        serviceOfferingVersion.setServiceRequirements(new ArrayList<>(serviceRequirements));
        this.serviceOfferingVersionJpaRepository.save(serviceOfferingVersion);
        LOG.info("Requirements of service offering version " + serviceOfferingVersion + " updated");
    }

    public ServiceOfferingVersion createServiceOfferingVersionWithAutoGeneratedId(
            ServiceOfferingVersionDTOApi serviceOfferingVersionDTOApi)
            throws ServiceOfferingNotFoundException, ServiceOfferingVersionCreateException {
        var serviceOffering = this.serviceOfferingHandler
                .getServiceOfferingById(serviceOfferingVersionDTOApi.getServiceOfferingId());

        serviceOfferingVersionDTOApi.setId(UUID.randomUUID());
        var serviceOfferingVersion = ObjectMapperUtils.map(serviceOfferingVersionDTOApi, ServiceOfferingVersion.class);
        serviceOfferingVersion.setServiceOffering(serviceOffering);

        return this.createOrUpdateServiceOfferingVersion(serviceOfferingVersion,
                serviceOfferingVersionDTOApi.getDependencies() != null, serviceOfferingVersionDTOApi.getBillOfMaterials());
    }

    public ServiceOfferingVersion createServiceOfferingVersionWithAutoGeneratedId(
            ServiceOfferingVersion serviceOfferingVersion)
            throws ServiceOfferingNotFoundException, ServiceOfferingVersionCreateException {
        serviceOfferingVersion.setId(UUID.randomUUID());
        return this.createOrUpdateServiceOfferingVersionWithId(serviceOfferingVersion);
    }

    public ServiceOfferingVersion createOrUpdateServiceOfferingVersionWithId(ServiceOfferingVersionDTOApi serviceOfferingVersionDTOApi)
            throws ServiceOfferingNotFoundException, ServiceOfferingVersionCreateException {
        var serviceOffering = this.serviceOfferingHandler
                .getServiceOfferingById(serviceOfferingVersionDTOApi.getServiceOfferingId());

        var serviceOfferingVersion = ObjectMapperUtils.map(serviceOfferingVersionDTOApi, ServiceOfferingVersion.class);
        serviceOfferingVersion.setServiceOffering(serviceOffering);

        // Without "dependencies" (null, e.g. a client that does not know them) an update keeps the stored ones
        return this.createOrUpdateServiceOfferingVersion(serviceOfferingVersion,
                serviceOfferingVersionDTOApi.getDependencies() != null, serviceOfferingVersionDTOApi.getBillOfMaterials());
    }

    /** Creates or updates a version, an update replaces the dependencies and keeps the bill of materials. */
    public ServiceOfferingVersion createOrUpdateServiceOfferingVersionWithId(ServiceOfferingVersion serviceOfferingVersion)
            throws ServiceOfferingNotFoundException, ServiceOfferingVersionCreateException {
        return this.createOrUpdateServiceOfferingVersion(serviceOfferingVersion, true, null);
    }

    /**
     * @param replaceDependencies whether an update replaces the stored dependencies with the ones of
     *                            {@code serviceOfferingVersion} (false: keeps them)
     * @param billOfMaterials     bill of materials to set, null keeps the stored one
     */
    private ServiceOfferingVersion createOrUpdateServiceOfferingVersion(ServiceOfferingVersion serviceOfferingVersion,
                                                                        boolean replaceDependencies,
                                                                        String billOfMaterials)
            throws ServiceOfferingNotFoundException, ServiceOfferingVersionCreateException {
        // Writes that can change the latest version of an offering are serialized, see checkLatestVersionDependencies
        synchronized (this.dependencyLock) {
            return this.createOrUpdateServiceOfferingVersionLocked(serviceOfferingVersion, replaceDependencies, billOfMaterials);
        }
    }

    private ServiceOfferingVersion createOrUpdateServiceOfferingVersionLocked(ServiceOfferingVersion serviceOfferingVersion,
                                                                              boolean replaceDependencies,
                                                                              String billOfMaterials)
            throws ServiceOfferingNotFoundException, ServiceOfferingVersionCreateException {
        // Check if service offering exists
        var serviceOffering = this.serviceOfferingHandler
                .getServiceOfferingById(serviceOfferingVersion.getServiceOffering().getId());
        // First, so that all checks and the content hash see the values. Only values of the same offering are restored
        var serviceOfferingId = serviceOffering.getId();
        OfferingSecrets.restore(serviceOfferingVersion, this.serviceOfferingVersionJpaRepository
                .findById(serviceOfferingVersion.getId())
                .filter(stored -> serviceOfferingId.equals(stored.getServiceOffering().getId())).orElse(null));

        if (replaceDependencies) {
            this.checkDependencies(serviceOffering.getId(), serviceOfferingVersion.getDependencies());
        }
        if (billOfMaterials != null) {
            CycloneDxBom.validate(billOfMaterials, this.billOfMaterialsMaxSize);
        }
        if (serviceOfferingVersion.getDeploymentDefinition() instanceof DockerComposeDeploymentDefinition composeDefinition) {
            DockerComposeFileParser.validate(composeDefinition);
        }

        var serviceOfferingVersionOptional = this.serviceOfferingVersionJpaRepository
                                                            .findById(serviceOfferingVersion.getId());
        // The change can make this version the latest one (new "version" value) even without new dependencies
        this.checkLatestVersionDependencies(serviceOffering.getId(), serviceOfferingVersion.getId(),
                new VersionCandidate(serviceOfferingVersion.getVersion(),
                        serviceOfferingVersionOptional.map(ServiceOfferingVersion::getCreated)
                                .orElse(serviceOfferingVersion.getCreated()),
                        replaceDependencies || serviceOfferingVersionOptional.isEmpty()
                                ? serviceOfferingVersion.getDependencies()
                                : serviceOfferingVersionOptional.get().getDependencies()));
        try {
            if (serviceOfferingVersionOptional.isPresent()) {
                var savedServiceOfferingVersion = serviceOfferingVersionOptional.get();
                if (!serviceOffering.getId().equals(savedServiceOfferingVersion.getServiceOffering().getId())) {
                    throw new ServiceOfferingVersionCreateException("Service offering version "
                            + savedServiceOfferingVersion.getId() + " belongs to another service offering than " + serviceOffering);
                }
                if (this.isInUse(savedServiceOfferingVersion.getId())) {
                    // Immutable: the same content (e.g. the initializer at every start) is accepted unchanged
                    keepUploadedFileFields(savedServiceOfferingVersion, serviceOfferingVersion);
                    if (serviceOfferingVersion.getDeploymentDefinition() == null) {
                        serviceOfferingVersion.setDeploymentDefinition(savedServiceOfferingVersion.getDeploymentDefinition());
                    }
                    if (!replaceDependencies) {
                        serviceOfferingVersion.setDependencies(new ArrayList<>(savedServiceOfferingVersion.getDependencies()));
                    }
                    if (!ServiceOfferingVersionContentHash.of(serviceOfferingVersion)
                            .equals(ServiceOfferingVersionContentHash.of(savedServiceOfferingVersion))) {
                        throw new ServiceOfferingVersionLockedException(savedServiceOfferingVersion.getId(),
                                "its content cannot be changed");
                    }
                    this.assertBillOfMaterialsNotReplaced(savedServiceOfferingVersion.getId(), billOfMaterials);
                }
                applyUpdate(savedServiceOfferingVersion, serviceOfferingVersion, replaceDependencies);
                serviceOfferingVersion = this.serviceOfferingVersionJpaRepository.save(savedServiceOfferingVersion);
                this.storeBillOfMaterials(serviceOfferingVersion.getId(), billOfMaterials);
                LOG.info("Service offering version " + serviceOfferingVersion + " of service offering " + serviceOffering + " updated");
                publisher.publishEvent(new ServiceOfferingVersionEvent(this, serviceOfferingVersion.getId(), ServiceOfferingVersionEvent.Operation.UPDATE));
            } else {
                // Path, name, type and hash of an uploaded archive are set by the file upload, never taken from a request
                if (serviceOfferingVersion.getDeploymentDefinition() instanceof FileArchiveDeploymentDefinition newArchive) {
                    newArchive.setFilePath("");
                    newArchive.setFileName("");
                    newArchive.setSha256("");
                    newArchive.setArchiveType("");
                }
                serviceOfferingVersion.setServiceOffering(serviceOffering);
                serviceOffering.getVersions().add(serviceOfferingVersion);
                serviceOffering = this.serviceOfferingHandler.saveServiceOffering(serviceOffering);
                this.storeBillOfMaterials(serviceOfferingVersion.getId(), billOfMaterials);
                LOG.info("Service offering version " + serviceOfferingVersion + " added to service offering " + serviceOffering);
                publisher.publishEvent(new ServiceOfferingVersionEvent(this, serviceOfferingVersion.getId(), ServiceOfferingVersionEvent.Operation.CREATE));
            }
        } catch (DataIntegrityViolationException e) {
            var errorMessage = String.valueOf(NestedExceptionUtils.getMostSpecificCause(e).getMessage());
            if (errorMessage.contains("Duplicate entry")
                    && errorMessage.contains("UniqueVersionNamePerServiceOffering")) {
                throw new ServiceOfferingVersionCreateException("Service offering " + serviceOffering + " has already a version '"
                        + serviceOfferingVersion.getVersion() + "'");
            } else {
                throw e;
            }
        }

        return serviceOfferingVersion;
    }

    /**
     * Replaces the editable content of a stored version with the one of an update (PUT semantics).
     *
     * <p>Not done with the {@link ObjectMapperUtils} model mapper: mapping onto an existing object merges instead of
     * replacing. It maps the polymorphic deployment definition only via the abstract {@code DeploymentDefinition} type
     * (so e.g. image name and tag of a Docker container were dropped), merges lists by index (removed service options,
     * requirements, ports and so on survived) and overwrote {@code created} with the request time. New instances also
     * make sure Hibernate sees the JSON columns as changed.
     *
     * @param replaceDependencies false keeps the stored dependencies (the update did not carry any)
     */
    static void applyUpdate(ServiceOfferingVersion savedVersion, ServiceOfferingVersion update,
                            boolean replaceDependencies) {
        savedVersion.setVersion(update.getVersion());
        savedVersion.setServiceOptionCategories(new ArrayList<>(update.getServiceOptionCategories()));
        savedVersion.setServiceRequirements(new ArrayList<>(update.getServiceRequirements()));
        savedVersion.setServiceRepositories(new ArrayList<>(update.getServiceRepositories()));
        savedVersion.setServicePorts(new ArrayList<>(update.getServicePorts()));
        savedVersion.setPostDeploymentCheck(update.getPostDeploymentCheck());
        if (replaceDependencies) {
            savedVersion.setDependencies(new ArrayList<>(update.getDependencies()));
        }

        var newDeploymentDefinition = update.getDeploymentDefinition();
        if (newDeploymentDefinition != null) {
            keepUploadedFileFields(savedVersion, update);
            savedVersion.setDeploymentDefinition(newDeploymentDefinition);
        }
    }

    /** Path, name and hash of an uploaded file are set by the file upload, never by an update. */
    static void keepUploadedFileFields(ServiceOfferingVersion savedVersion, ServiceOfferingVersion update) {
        var newDeploymentDefinition = update.getDeploymentDefinition();
        if (newDeploymentDefinition instanceof FileArtifactDeploymentDefinition newFile
                && savedVersion.getDeploymentDefinition() instanceof FileArtifactDeploymentDefinition savedFile
                && newDeploymentDefinition.getClass() == savedVersion.getDeploymentDefinition().getClass()) {
            newFile.setFilePath(savedFile.getFilePath());
            newFile.setFileName(savedFile.getFileName());
            newFile.setSha256(savedFile.getSha256());
            if (newDeploymentDefinition instanceof FileArchiveDeploymentDefinition newArchive
                    && savedFile instanceof FileArchiveDeploymentDefinition savedArchive) {
                newArchive.setArchiveType(savedArchive.getArchiveType());
            }
        }
    }

    /**
     * Checks the format of the dependencies of a version: each needs a service offering id and a valid version range.
     *
     * @throws InvalidServiceOfferingVersionDependencyException if a dependency is not valid
     */
    static void validateDependencies(List<ServiceOfferingVersionDependency> dependencies) {
        if (dependencies == null) {
            return;
        }
        for (var dependency : dependencies) {
            if (dependency == null || dependency.getServiceOfferingId() == null) {
                throw new InvalidServiceOfferingVersionDependencyException("Dependency without service offering id");
            }
            try {
                VersionRange.parse(dependency.getVersionRange());
            } catch (IllegalArgumentException e) {
                throw new InvalidServiceOfferingVersionDependencyException("Dependency on service offering '"
                        + dependency.getServiceOfferingId() + "': " + e.getMessage());
            }
        }
    }

    /**
     * Checks the dependencies a version of a service offering is to be saved with: their format
     * ({@link #validateDependencies(List)}), that they do not point to the own offering and that they do not close a
     * cycle.
     *
     * <p>A dependency on a service offering that does not exist (yet) is accepted with a warning: catalogs are
     * imported in no particular order (initializer, Git repositories), so the offering may come later. Whether it
     * runs is checked when the version is ordered (missing dependency, see the offering dependency enforcement).
     * This applies to the REST API as well, which the initializer uses.
     *
     * <p>Cycle rule: the dependencies of an offering are those of its latest version (highest version by
     * {@link VersionRange#compareVersions}, the newest one if equal). The version being saved must not depend,
     * directly or through the latest versions of other offerings, on its own offering (A -> B -> A). Older versions
     * of other offerings are not considered. Offerings that do not exist have no dependencies.
     *
     * @throws InvalidServiceOfferingVersionDependencyException if a dependency is not valid
     */
    void checkDependencies(UUID serviceOfferingId, List<ServiceOfferingVersionDependency> dependencies) {
        validateDependencies(dependencies);
        if (dependencies == null || dependencies.isEmpty()) {
            return;
        }
        for (var dependency : dependencies) {
            if (serviceOfferingId.equals(dependency.getServiceOfferingId())) {
                throw new InvalidServiceOfferingVersionDependencyException(
                        "A version can not depend on its own service offering '" + serviceOfferingId + "'");
            }
            if (!this.serviceOfferingJpaRepository.existsById(dependency.getServiceOfferingId())) {
                LOG.warn("Version of service offering '" + serviceOfferingId + "' depends on service offering '"
                        + dependency.getServiceOfferingId() + "', which does not exist (yet); checked when ordered");
            }
        }
        var cycle = findDependencyCycle(serviceOfferingId, dependencies, this::dependenciesOfLatestVersion);
        if (!cycle.isEmpty()) {
            throw new InvalidServiceOfferingVersionDependencyException("Dependencies form a cycle of service offerings: "
                    + String.join(" -> ", cycle.stream().map(UUID::toString).toList()));
        }
    }

    /**
     * Searches a path from {@code serviceOfferingId} through {@code dependencies} and then the dependencies of the
     * other offerings back to {@code serviceOfferingId}.
     *
     * @param dependenciesOfOffering the offerings an offering depends on
     * @return the offerings of the cycle, starting and ending with {@code serviceOfferingId}; empty if there is none
     */
    static List<UUID> findDependencyCycle(UUID serviceOfferingId, List<ServiceOfferingVersionDependency> dependencies,
                                          java.util.function.Function<UUID, Set<UUID>> dependenciesOfOffering) {
        var start = new LinkedHashSet<UUID>();
        for (var dependency : dependencies) {
            start.add(dependency.getServiceOfferingId());
        }
        // Breadth-first search, remembering where each offering was reached from to report the path
        var reachedFrom = new HashMap<UUID, UUID>();
        var queue = new ArrayDeque<UUID>();
        for (var offeringId : start) {
            reachedFrom.put(offeringId, serviceOfferingId);
            queue.add(offeringId);
        }
        var cache = new HashMap<UUID, Set<UUID>>();
        while (!queue.isEmpty()) {
            var offeringId = queue.poll();
            for (var next : cache.computeIfAbsent(offeringId,
                    id -> java.util.Objects.requireNonNullElse(dependenciesOfOffering.apply(id), Set.<UUID>of()))) {
                if (serviceOfferingId.equals(next)) {
                    var path = new ArrayList<UUID>();
                    path.add(serviceOfferingId);
                    for (var current = offeringId; !serviceOfferingId.equals(current); current = reachedFrom.get(current)) {
                        path.add(0, current);
                    }
                    path.add(0, serviceOfferingId);
                    return path;
                }
                if (!reachedFrom.containsKey(next)) {
                    reachedFrom.put(next, offeringId);
                    queue.add(next);
                }
            }
        }
        return List.of();
    }

    /** A version as it is after a change: what decides whether it is the latest one and what it depends on */
    record VersionCandidate(String version, java.util.Date created, List<ServiceOfferingVersionDependency> dependencies) {
    }

    private static final Comparator<VersionCandidate> LATEST_ORDER =
            Comparator.comparing(VersionCandidate::version, VersionRange.VERSION_COMPARATOR)
                    .thenComparing(VersionCandidate::created, Comparator.nullsFirst(Comparator.naturalOrder()));

    private static Set<UUID> offeringIdsOf(List<ServiceOfferingVersionDependency> dependencies) {
        var offeringIds = new HashSet<UUID>();
        if (dependencies != null) {
            for (var dependency : dependencies) {
                if (dependency != null && dependency.getServiceOfferingId() != null) {
                    offeringIds.add(dependency.getServiceOfferingId());
                }
            }
        }
        return offeringIds;
    }

    /** The offerings the latest version of an offering depends on, see {@link #checkDependencies} */
    private Set<UUID> dependenciesOfLatestVersion(UUID serviceOfferingId) {
        return this.serviceOfferingVersionJpaRepository.findByServiceOfferingId(serviceOfferingId).stream()
                .map(v -> new VersionCandidate(v.getVersion(), v.getCreated(), v.getDependencies()))
                .max(LATEST_ORDER)
                .map(candidate -> offeringIdsOf(candidate.dependencies()))
                .orElse(Set.of());
    }

    /**
     * Keeps the cycle rule when the latest version of an offering changes: changing the {@code version} value of a
     * version or deleting the latest version makes another version the latest one, whose dependencies count from then
     * on. Checks the dependencies of the latest version the offering has after the change.
     *
     * <p>Call it while holding {@link #dependencyLock} (the check and the write form one step), otherwise parallel
     * changes of two offerings can each pass and together close a cycle. This covers one Service Management instance.
     *
     * @param versionId the version that is created, changed (with {@code changed}) or deleted (without it)
     * @param changed   the version as it is after the change, null if it is deleted
     * @throws InvalidServiceOfferingVersionDependencyException if the dependencies of the new latest version form a cycle
     */
    void checkLatestVersionDependencies(UUID serviceOfferingId, UUID versionId, VersionCandidate changed) {
        var candidates = new ArrayList<VersionCandidate>();
        for (var stored : this.serviceOfferingVersionJpaRepository.findByServiceOfferingId(serviceOfferingId)) {
            if (!stored.getId().equals(versionId)) {
                candidates.add(new VersionCandidate(stored.getVersion(), stored.getCreated(), stored.getDependencies()));
            }
        }
        if (changed != null) {
            candidates.add(changed);
        }
        var latest = candidates.stream().max(LATEST_ORDER);
        if (latest.isEmpty() || latest.get().dependencies() == null || latest.get().dependencies().isEmpty()) {
            return;
        }
        var dependencies = latest.get().dependencies().stream()
                .filter(d -> d != null && d.getServiceOfferingId() != null).toList();
        var cycle = findDependencyCycle(serviceOfferingId, dependencies, this::dependenciesOfLatestVersion);
        if (!cycle.isEmpty()) {
            throw new InvalidServiceOfferingVersionDependencyException("Dependencies form a cycle of service offerings: "
                    + String.join(" -> ", cycle.stream().map(UUID::toString).toList()));
        }
    }

    /**
     * The bill of materials (CycloneDX JSON) of a version.
     *
     * @throws BillOfMaterialsNotFoundException if the version has none
     */
    public String getBillOfMaterials(UUID serviceOfferingId, UUID serviceOfferingVersionId)
            throws ServiceOfferingNotFoundException, ServiceOfferingVersionNotFoundException {
        // Checks that the version belongs to the offering
        this.getServiceOfferingVersionById(serviceOfferingId, serviceOfferingVersionId);
        return this.billOfMaterialsJpaRepository.findContentByServiceOfferingVersionId(serviceOfferingVersionId)
                .filter(billOfMaterials -> !billOfMaterials.isBlank())
                .orElseThrow(() -> new BillOfMaterialsNotFoundException(serviceOfferingVersionId));
    }

    /** Whether a version has a bill of materials (without loading it) */
    public boolean hasBillOfMaterials(UUID serviceOfferingVersionId) {
        return this.billOfMaterialsJpaRepository.existsById(serviceOfferingVersionId);
    }

    /** The ones of the given versions that have a bill of materials (without loading them) */
    public Set<UUID> getVersionIdsWithBillOfMaterials(Collection<UUID> serviceOfferingVersionIds) {
        if (serviceOfferingVersionIds.isEmpty()) {
            return Set.of();
        }
        return this.billOfMaterialsJpaRepository.findServiceOfferingVersionIdsIn(serviceOfferingVersionIds);
    }

    /**
     * Sets or replaces the bill of materials of a version after checking it (size, see
     * {@code service-management.bill-of-materials.max-size}, and {@link CycloneDxBom#parse(String)}).
     *
     * @throws org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.BillOfMaterialsTooLargeException
     *         (413) if it is too large
     * @throws InvalidBillOfMaterialsException (400) if it is no CycloneDX JSON document
     */
    public void setBillOfMaterials(UUID serviceOfferingId, UUID serviceOfferingVersionId, String billOfMaterials)
            throws ServiceOfferingNotFoundException, ServiceOfferingVersionNotFoundException {
        CycloneDxBom.validate(billOfMaterials, this.billOfMaterialsMaxSize);
        var serviceOfferingVersion = this.getServiceOfferingVersionById(serviceOfferingId, serviceOfferingVersionId);
        this.assertBillOfMaterialsNotReplaced(serviceOfferingVersionId, billOfMaterials);
        this.storeBillOfMaterials(serviceOfferingVersionId, billOfMaterials);
        LOG.info("Bill of materials of service offering version " + serviceOfferingVersion + " set");
        publisher.publishEvent(new ServiceOfferingVersionEvent(this, serviceOfferingVersionId, ServiceOfferingVersionEvent.Operation.UPDATE));
    }

    /** Removes the bill of materials of a version. */
    public void deleteBillOfMaterials(UUID serviceOfferingId, UUID serviceOfferingVersionId)
            throws ServiceOfferingNotFoundException, ServiceOfferingVersionNotFoundException {
        var serviceOfferingVersion = this.getServiceOfferingVersionById(serviceOfferingId, serviceOfferingVersionId);
        if (!this.billOfMaterialsJpaRepository.existsById(serviceOfferingVersionId)) {
            throw new BillOfMaterialsNotFoundException(serviceOfferingVersionId);
        }
        this.assertNotInUse(serviceOfferingVersionId, "its bill of materials cannot be removed");
        this.billOfMaterialsJpaRepository.deleteById(serviceOfferingVersionId);
        this.billOfMaterialsSummaryCache.invalidate(serviceOfferingVersionId);
        LOG.info("Bill of materials of service offering version " + serviceOfferingVersion + " removed");
        publisher.publishEvent(new ServiceOfferingVersionEvent(this, serviceOfferingVersionId, ServiceOfferingVersionEvent.Operation.UPDATE));
    }

    /**
     * The bill of materials is part of the provenance of what was installed: once a version is in use, an existing
     * one cannot be replaced by a different one (the same content is accepted, a missing one can still be added).
     */
    private void assertBillOfMaterialsNotReplaced(UUID serviceOfferingVersionId, String billOfMaterials) {
        if (billOfMaterials == null || !this.isInUse(serviceOfferingVersionId)) {
            return;
        }
        this.billOfMaterialsJpaRepository.findById(serviceOfferingVersionId)
                .filter(existing -> !existing.getContent().equals(billOfMaterials))
                .ifPresent(existing -> {
                    throw new ServiceOfferingVersionLockedException(serviceOfferingVersionId,
                            "its bill of materials cannot be replaced");
                });
    }

    /** Stores a checked bill of materials of a saved version, null does nothing */
    private void storeBillOfMaterials(UUID serviceOfferingVersionId, String billOfMaterials) {
        if (billOfMaterials == null) {
            return;
        }
        var entity = this.billOfMaterialsJpaRepository.findById(serviceOfferingVersionId)
                .map(existing -> {
                    existing.setContent(billOfMaterials);
                    return existing;
                })
                .orElseGet(() -> new ServiceOfferingVersionBillOfMaterials(serviceOfferingVersionId, billOfMaterials));
        this.billOfMaterialsJpaRepository.save(entity);
        this.billOfMaterialsSummaryCache.invalidate(serviceOfferingVersionId);
    }

    public void createOrUpdateServiceOfferingFile(UUID serviceOfferingId, UUID serviceOfferingVersionId, MultipartFile file) throws ServiceOfferingNotFoundException, ServiceOfferingVersionNotFoundException, MinioRemoveObjectException, MinioUploadException, MinioBucketCreateException, MinioObjectPathNameException, MinioBucketNameException {

        if(file.isEmpty()){
            throw new IllegalArgumentException("File is empty");
        }

        var serviceOfferingVersion = this.getServiceOfferingVersionById(serviceOfferingId, serviceOfferingVersionId);
        var deploymentDefinition = serviceOfferingVersion.getDeploymentDefinition();
        if (!(deploymentDefinition instanceof FileArtifactDeploymentDefinition fileDefinition)) {
            return;
        }

        var originalFilename = file.getOriginalFilename() == null ? "" : FilenameUtils.getName(file.getOriginalFilename());
        String objectName;
        if (deploymentDefinition instanceof CodesysDeploymentDefinition) {
            if(!FilenameUtils.getExtension(originalFilename).equals("zip")){
                throw new IllegalArgumentException("File Format not supported");
            }
            objectName = versionPath(serviceOfferingId, serviceOfferingVersionId) + "application.zip";
        } else {
            var archiveType = FileArchiveValidator.archiveTypeOf(originalFilename);
            if (archiveType == null) {
                throw new IllegalArgumentException("File Format not supported, expected .tar.gz, .tgz or .zip");
            }
            if (file.getSize() > this.maxFileSize.toBytes()) {
                throw new IllegalArgumentException("File is larger than the limit of " + this.maxFileSize);
            }
            try (var in = file.getInputStream()) {
                FileArchiveValidator.validate(archiveType, in);
            } catch (IOException e) {
                throw new IllegalArgumentException("File could not be read", e);
            }
            var archiveDefinition = (FileArchiveDeploymentDefinition) deploymentDefinition;
            archiveDefinition.setArchiveType(archiveType);
            objectName = versionPath(serviceOfferingId, serviceOfferingVersionId) + "archive." + archiveType;
        }

        // The files of a version that is already used (ordered, instantiated, approved) are fixed: new version instead
        this.assertNotInUse(serviceOfferingVersionId, "its file cannot be replaced");

        if (!fileDefinition.getFilePath().isEmpty() && minioClient.objectExist(BUCKET_NAME, fileDefinition.getFilePath())){
            minioClient.removeObject(BUCKET_NAME, fileDefinition.getFilePath());
        }

        String sha256;
        try (var in = new DigestInputStream(file.getInputStream(), MessageDigest.getInstance("SHA-256"))) {
            minioClient.putObject(BUCKET_NAME, objectName, in, file.getSize(), file.getContentType());
            sha256 = HexFormat.of().formatHex(in.getMessageDigest().digest());
        } catch (IOException | NoSuchAlgorithmException e) {
            throw new MinioUploadException(BUCKET_NAME, objectName);
        }

        fileDefinition.setFilePath(objectName);
        fileDefinition.setFileName(originalFilename);
        fileDefinition.setSha256(sha256);
        serviceOfferingVersion.setDeploymentDefinition(deploymentDefinition);

        // The version already belongs to the service offering. Saving the offering again with the version added
        // would merge a second, stale copy of it (entities are detached between repository calls, no open-in-view).
        this.serviceOfferingVersionJpaRepository.save(serviceOfferingVersion);
    }

    private static String versionPath(UUID serviceOfferingId, UUID serviceOfferingVersionId) {
        return "/service-offering/" + serviceOfferingId + "/version/" + serviceOfferingVersionId + "/";
    }

    public ServiceOfferingFile getServiceOfferingFile(UUID serviceOfferingId, UUID serviceOfferingVersionId, String fileName) throws Exception {
        if(fileName.isEmpty()){
            throw new IllegalArgumentException("Filename is empty");
        }

        var serviceOfferingVersionOptional = this.serviceOfferingVersionJpaRepository
                .findById(serviceOfferingVersionId);

        if(serviceOfferingVersionOptional.isEmpty()){
            throw new ServiceOfferingVersionNotFoundException(serviceOfferingVersionId);
        }

        var deploymentDefinition = serviceOfferingVersionOptional.get().getDeploymentDefinition();
        if (deploymentDefinition instanceof FileArtifactDeploymentDefinition fileDefinition) {
            if (fileDefinition.getFilePath().isEmpty() || !minioClient.objectExist(BUCKET_NAME, fileDefinition.getFilePath())) {
                throw new IllegalArgumentException("No file uploaded");
            }
            var inputStream = minioClient.getObject(BUCKET_NAME, fileDefinition.getFilePath());
            var downloadName = fileDefinition.getFileName().isEmpty() ? fileName : fileDefinition.getFileName();
            return new ServiceOfferingFile(downloadName, inputStream);
        }

        throw new IllegalArgumentException("No file found");
    }


    public void deleteServiceOfferingVersionById(UUID serviceOfferingId, UUID serviceOfferingVersionId)
            throws ServiceOfferingNotFoundException, ServiceOfferingVersionNotFoundException {
        synchronized (this.dependencyLock) {
            this.deleteServiceOfferingVersionByIdLocked(serviceOfferingId, serviceOfferingVersionId);
        }
    }

    private void deleteServiceOfferingVersionByIdLocked(UUID serviceOfferingId, UUID serviceOfferingVersionId)
            throws ServiceOfferingNotFoundException, ServiceOfferingVersionNotFoundException {
        // Check if service offering and service offering version exist
        var serviceOffering = this.serviceOfferingHandler.getServiceOfferingById(serviceOfferingId);
        var serviceOfferingVersion
                = this.getServiceOfferingVersionById(serviceOfferingId, serviceOfferingVersionId);
        this.assertNotInUse(serviceOfferingVersionId, "it cannot be deleted");
        // An older version becomes the latest one: its dependencies must not close a cycle
        this.checkLatestVersionDependencies(serviceOfferingId, serviceOfferingVersionId, null);
        // By id: the entities are detached and compare by identity, the instances in the collection are other ones
        serviceOffering.getVersions().removeIf(v -> v.getId().equals(serviceOfferingVersionId));

        if (serviceOfferingVersion.getDeploymentDefinition() instanceof FileArtifactDeploymentDefinition fileDefinition
                && !fileDefinition.getFilePath().isEmpty()) {
            try {
                minioClient.removeObject(BUCKET_NAME, fileDefinition.getFilePath());
            } catch (MinioRemoveObjectException | MinioObjectPathNameException | MinioBucketNameException e) {
                LOG.error("Could not remove Object " + fileDefinition.getFilePath(), e);
            }
        }

        // The bill of materials row goes with the version (ON DELETE CASCADE)
        this.serviceOfferingVersionJpaRepository.deleteById(serviceOfferingVersionId);
        this.billOfMaterialsSummaryCache.invalidate(serviceOfferingVersionId);
        LOG.info("Service offering version " + serviceOfferingVersion + " deleted for service offering " + serviceOffering);
        publisher.publishEvent(new ServiceOfferingVersionEvent(this, serviceOfferingVersionId, ServiceOfferingVersionEvent.Operation.DELETE));
    }

    public void deleteServiceOfferingVersionByName(UUID serviceOfferingId, String serviceOfferingVersionName)
            throws ServiceOfferingNotFoundException, ServiceOfferingVersionNotFoundException {
        var serviceOfferingVersions = this.serviceOfferingVersionJpaRepository
                .findByVersion(serviceOfferingVersionName);

        if (serviceOfferingVersions.size() == 0) {
            throw new ServiceOfferingVersionNotFoundException(serviceOfferingVersionName);
        }

        this.deleteServiceOfferingVersionById(serviceOfferingId, serviceOfferingVersions.get(0).getId());
    }

    /**
     * The id of an offering comes from the file in the repository. The first import of a repository may take over a
     * stored offering only if it belongs to the vendor the repository was added for.
     */
    private void checkOfferingOfImport(ServiceOfferingCreateOrUpdateRequest request) {
        if (request.getGitRepository() == null || request.getGitRepository().getServiceOffering() != null) {
            return;
        }
        try {
            var stored = this.serviceOfferingHandler.getServiceOfferingById(request.getId());
            if (!stored.getServiceVendor().getId().equals(request.getServiceVendorId())) {
                throw new ServiceVendorAccessDenied("Service offering '" + request.getId() + "' of the repository '"
                        + request.getGitRepository().getRepositoryUrl() + "' belongs to another service vendor");
            }
        } catch (ServiceOfferingNotFoundException e) {
            // Does not exist yet, it is created
        }
    }

    @Override
    public ServiceOffering onNewServiceOfferingVersionsDetected(Object sender, ServiceOfferingCreateOrUpdateRequest serviceOfferingCreateOrUpdateRequest,
                                                                List<ServiceOfferingVersionDTOApi> newServiceOfferingVersions)
            throws ServiceVendorNotFoundException, ServiceCategoryNotFoundException, ServiceOfferingVersionCreateException, ServiceOfferingNotFoundException {
        if (serviceOfferingCreateOrUpdateRequest.getId() == null) {
            serviceOfferingCreateOrUpdateRequest.setId(UUID.randomUUID());
        }
        this.checkOfferingOfImport(serviceOfferingCreateOrUpdateRequest);
        var serviceOffering = this.serviceOfferingHandler.createOrUpdateServiceOfferingWithId(serviceOfferingCreateOrUpdateRequest);

        for (var newServiceOfferingVersion : newServiceOfferingVersions) {
            newServiceOfferingVersion.setServiceOfferingId(serviceOffering.getId());
            // An invalid (or too large) bill of materials must not prevent the import of the version
            if (newServiceOfferingVersion.getBillOfMaterials() != null) {
                try {
                    CycloneDxBom.validate(newServiceOfferingVersion.getBillOfMaterials(), this.billOfMaterialsMaxSize);
                } catch (InvalidBillOfMaterialsException e) {
                    LOG.warn("Ignoring bill of materials of version '" + newServiceOfferingVersion.getVersion()
                            + "' of service offering " + serviceOffering + ": " + e.getMessage());
                    newServiceOfferingVersion.setBillOfMaterials(null);
                }
            }
            try {
                this.createOrUpdateServiceOfferingVersionWithId(newServiceOfferingVersion);
            } catch (InvalidServiceOfferingVersionDependencyException e) {
                LOG.error("Skipping version '" + newServiceOfferingVersion.getVersion() + "' of service offering "
                        + serviceOffering + ", its dependencies are invalid: " + e.getMessage());
            } catch (MaskedSecretWithoutValueException e) {
                LOG.error("Skipping version '" + newServiceOfferingVersion.getVersion() + "' of service offering "
                        + serviceOffering + ": " + e.getMessage());
            } catch (InvalidDockerComposeFileException e) {
                LOG.error("Skipping version '" + newServiceOfferingVersion.getVersion() + "' of service offering "
                        + serviceOffering + ", its compose file is invalid: " + e.getMessage());
            } catch (ServiceOfferingVersionLockedException e) {
                // The content of a version that is in use changed in the repository: keep the stored version and
                // go on with the other versions of the sync
                LOG.error("Skipping version '" + newServiceOfferingVersion.getVersion() + "' of service offering "
                        + serviceOffering + ", it is in use and cannot be changed: " + e.getMessage());
            }
        }

        serviceOffering = this.serviceOfferingHandler.getServiceOfferingById(serviceOffering.getId());

        return serviceOffering;
    }

    @Override
    public void onServiceOfferingVersionTagsDeleted(Object sender, UUID serviceOfferingId, List<String> serviceOfferingVersionNames)
            throws ServiceOfferingNotFoundException, ServiceOfferingVersionNotFoundException {
        for (var serviceOfferingVersionName : serviceOfferingVersionNames) {
            this.deleteServiceOfferingVersionByName(serviceOfferingId, serviceOfferingVersionName);
        }
    }
}

