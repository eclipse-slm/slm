package org.eclipse.slm.service_management.features.service_deployment.impl.dependencies;

import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.service_management.features.service_deployment.api.dependencies.OfferingDependencyEnforcement;
import org.eclipse.slm.service_management.features.service_deployment.api.dependencies.OfferingDependencyViolation;
import org.eclipse.slm.service_management.features.service_deployment.api.dependencies.OfferingDependencyViolationReason;
import org.eclipse.slm.service_management.features.service_deployment.api.dependencies.OfferingDependent;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstance;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancePersistence;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.ServiceOfferingVersionNotFoundException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersion;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.dependencies.ServiceOfferingVersionDependency;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.dependencies.ServiceOfferingVersionDependencyScope;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.dependencies.VersionRange;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferings.ServiceOfferingJpaRepository;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions.ServiceOfferingVersionJpaRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Checks the dependencies of service offering versions ({@link ServiceOfferingVersion#getDependencies()}) against the
 * deployed service instances. A service instance counts as running as long as it exists (it is removed when it is
 * undeployed).
 */
@Component
public class OfferingDependencyChecker {

    private static final Logger LOG = LoggerFactory.getLogger(OfferingDependencyChecker.class);

    private final ServiceInstancePersistence serviceInstancePersistence;

    private final ServiceOfferingVersionJpaRepository serviceOfferingVersionRepository;

    private final ServiceOfferingJpaRepository serviceOfferingRepository;

    private final OfferingDependencyEnforcement enforcement;

    public OfferingDependencyChecker(ServiceInstancePersistence serviceInstancePersistence,
                                     ServiceOfferingVersionJpaRepository serviceOfferingVersionRepository,
                                     ServiceOfferingJpaRepository serviceOfferingRepository,
                                     @Value("${service-management.offering-dependencies.enforcement:WARN}")
                                     OfferingDependencyEnforcement enforcement) {
        this.serviceInstancePersistence = serviceInstancePersistence;
        this.serviceOfferingVersionRepository = serviceOfferingVersionRepository;
        this.serviceOfferingRepository = serviceOfferingRepository;
        this.enforcement = enforcement;
    }

    public OfferingDependencyEnforcement getEnforcement() {
        return enforcement;
    }

    /**
     * The dependencies of a version that are not fulfilled if one of its instances runs on a resource: for each
     * dependency an instance of the required offering in a matching version has to exist, on the same resource for
     * scope {@link ServiceOfferingVersionDependencyScope#SAME_RESOURCE} (all instances on the resource count, the
     * deploying user has access to the resource), among the instances the user can access for
     * {@link ServiceOfferingVersionDependencyScope#ANY}.
     *
     * @param serviceOfferingVersionId version to be deployed (or updated / rolled back to)
     * @param resourceId               resource (or cluster) the instance runs on, only needed for SAME_RESOURCE
     *                                 dependencies
     * @param userContext              user that deploys
     * @return violated dependencies, empty if all are fulfilled
     */
    public List<OfferingDependencyViolation> check(UUID serviceOfferingVersionId, @Nullable UUID resourceId,
                                                   UserContext userContext)
            throws ServiceOfferingVersionNotFoundException {
        var serviceOfferingVersion = this.serviceOfferingVersionRepository.findById(serviceOfferingVersionId)
                .orElseThrow(() -> new ServiceOfferingVersionNotFoundException(serviceOfferingVersionId));
        return this.check(serviceOfferingVersion, resourceId, userContext);
    }

    /** See {@link #check(UUID, UUID, UserContext)}. */
    public List<OfferingDependencyViolation> check(ServiceOfferingVersion serviceOfferingVersion, @Nullable UUID resourceId,
                                                   UserContext userContext) {
        var dependencies = serviceOfferingVersion.getDependencies();
        if (dependencies == null || dependencies.isEmpty()) {
            return List.of();
        }

        List<ServiceInstance> accessibleInstances = null;
        List<ServiceInstance> instancesOnResource = null;
        var versionNames = new HashMap<UUID, Optional<String>>();
        var violations = new ArrayList<OfferingDependencyViolation>();
        for (var dependency : dependencies) {
            var range = VersionRange.parse(dependency.getVersionRange());
            List<ServiceInstance> candidates;
            String where;
            if (dependency.getScope() == ServiceOfferingVersionDependencyScope.SAME_RESOURCE) {
                if (resourceId == null) {
                    candidates = List.of();
                } else {
                    if (instancesOnResource == null) {
                        instancesOnResource = this.serviceInstancePersistence.getByResourceIdUnfiltered(resourceId);
                    }
                    candidates = instancesOnResource;
                }
                where = "on resource '" + resourceId + "'";
            } else {
                if (accessibleInstances == null) {
                    accessibleInstances = this.serviceInstancePersistence.getAccessible(userContext);
                }
                candidates = accessibleInstances;
                where = "among the accessible service instances";
            }

            var foundVersions = candidates.stream()
                    .filter(instance -> Objects.equals(instance.getServiceOfferingId(), dependency.getServiceOfferingId()))
                    .map(instance -> versionNames.computeIfAbsent(instance.getServiceOfferingVersionId(), this::versionName))
                    .flatMap(Optional::stream)
                    .distinct()
                    .toList();
            var offeringName = this.offeringName(dependency.getServiceOfferingId());
            if (foundVersions.isEmpty()) {
                violations.add(new OfferingDependencyViolation(serviceOfferingVersion.getId(), dependency,
                        OfferingDependencyViolationReason.MISSING, List.of(),
                        "Requires a service instance of '" + offeringName + "' in version " + range + " " + where
                                + ", none found"));
            } else if (foundVersions.stream().noneMatch(range::matches)) {
                violations.add(new OfferingDependencyViolation(serviceOfferingVersion.getId(), dependency,
                        OfferingDependencyViolationReason.VERSION_MISMATCH, foundVersions,
                        "Requires a service instance of '" + offeringName + "' in version " + range + " " + where
                                + ", found only version(s) " + String.join(", ", foundVersions)));
            }
        }
        return violations;
    }

    /**
     * Checks the dependencies like {@link #check(ServiceOfferingVersion, UUID, UserContext)} and applies the configured
     * {@link OfferingDependencyEnforcement}: logs violations (WARN) or rejects with HTTP 409 (ENFORCE).
     *
     * @return the violations (only with WARN, ENFORCE throws if there are any)
     * @throws ResponseStatusException 409 with ENFORCE if a dependency is not fulfilled
     */
    public List<OfferingDependencyViolation> checkAndEnforce(ServiceOfferingVersion serviceOfferingVersion,
                                                             @Nullable UUID resourceId, UserContext userContext) {
        var violations = this.check(serviceOfferingVersion, resourceId, userContext);
        if (violations.isEmpty()) {
            return violations;
        }
        var message = "Dependencies of service offering version " + serviceOfferingVersion + " not fulfilled: "
                + violations.stream().map(OfferingDependencyViolation::message).collect(Collectors.joining("; "));
        if (this.enforcement == OfferingDependencyEnforcement.ENFORCE) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, message);
        }
        LOG.warn(message);
        return violations;
    }

    /**
     * The deployed service instances whose versions depend on a service offering, e.g. to find the instances affected
     * by an update or rollback of an instance of the offering. Not filtered by user, the caller filters (e.g. by
     * resource and {@link ServiceOfferingVersionDependencyScope}).
     *
     * @param serviceOfferingId        the service offering depended on
     * @param serviceOfferingVersionId optional version of that offering, e.g. the target of a rollback: each result
     *                                 tells whether it satisfies the version range of the dependency
     */
    public List<OfferingDependent> findDependents(UUID serviceOfferingId, @Nullable UUID serviceOfferingVersionId) {
        String targetVersion = null;
        if (serviceOfferingVersionId != null) {
            targetVersion = this.versionName(serviceOfferingVersionId).orElse(null);
        }

        var dependenciesByVersion = new HashMap<UUID, List<ServiceOfferingVersionDependency>>();
        var dependents = new ArrayList<OfferingDependent>();
        for (var instance : this.serviceInstancePersistence.getAllUnfiltered()) {
            var dependencies = dependenciesByVersion.computeIfAbsent(instance.getServiceOfferingVersionId(),
                    versionId -> this.serviceOfferingVersionRepository.findById(versionId)
                            .map(ServiceOfferingVersion::getDependencies)
                            .orElse(List.of()));
            for (var dependency : dependencies) {
                if (!serviceOfferingId.equals(dependency.getServiceOfferingId())) {
                    continue;
                }
                Boolean satisfied = null;
                if (serviceOfferingVersionId != null) {
                    satisfied = targetVersion != null && VersionRange.parse(dependency.getVersionRange()).matches(targetVersion);
                }
                dependents.add(new OfferingDependent(instance.getId(), instance.getResourceId(),
                        instance.getServiceOfferingId(), instance.getServiceOfferingVersionId(), dependency, satisfied));
            }
        }
        return dependents;
    }

    private Optional<String> versionName(UUID serviceOfferingVersionId) {
        return this.serviceOfferingVersionRepository.findById(serviceOfferingVersionId).map(ServiceOfferingVersion::getVersion);
    }

    private String offeringName(UUID serviceOfferingId) {
        if (serviceOfferingId == null) {
            return "null";
        }
        return this.serviceOfferingRepository.findById(serviceOfferingId)
                .map(o -> o.getName())
                .orElse(serviceOfferingId.toString());
    }

}
