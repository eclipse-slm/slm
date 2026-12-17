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
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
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
     * scope {@link ServiceOfferingVersionDependencyScope#SAME_RESOURCE}, among the instances the user can access for
     * {@link ServiceOfferingVersionDependencyScope#ANY}.
     *
     * <p>SAME_RESOURCE counts all instances on the resource (e.g. a model server of another group serves an agent as
     * well); the caller has to make sure the user may access the resource. The violations only tell versions of
     * instances the user can access: if only instances of others are there in a version out of range, the violation
     * is a {@link OfferingDependencyViolationReason#VERSION_MISMATCH} without versions.
     *
     * @param serviceOfferingId        offering the version has to belong to
     * @param serviceOfferingVersionId version to be deployed (or updated / rolled back to)
     * @param resourceId               resource (or cluster) the instance runs on, only needed for SAME_RESOURCE
     *                                 dependencies
     * @param userContext              user that deploys
     * @return violated dependencies, empty if all are fulfilled
     */
    public List<OfferingDependencyViolation> check(UUID serviceOfferingId, UUID serviceOfferingVersionId,
                                                   @Nullable UUID resourceId, UserContext userContext)
            throws ServiceOfferingVersionNotFoundException {
        var serviceOfferingVersion = this.serviceOfferingVersionRepository.findById(serviceOfferingVersionId)
                .filter(version -> version.getServiceOffering() != null
                        && serviceOfferingId.equals(version.getServiceOffering().getId()))
                .orElseThrow(() -> new ServiceOfferingVersionNotFoundException(serviceOfferingVersionId));
        return this.check(serviceOfferingVersion, resourceId, userContext);
    }

    /** See {@link #check(UUID, UUID, UUID, UserContext)}. */
    public List<OfferingDependencyViolation> check(ServiceOfferingVersion serviceOfferingVersion, @Nullable UUID resourceId,
                                                   UserContext userContext) {
        var dependencies = serviceOfferingVersion.getDependencies();
        if (dependencies == null || dependencies.isEmpty()) {
            return List.of();
        }

        List<ServiceInstance> accessibleInstances = null;
        Set<UUID> accessibleInstanceIds = null;
        List<ServiceInstance> instancesOnResource = null;
        var versionNames = new HashMap<UUID, Optional<String>>();
        var violations = new ArrayList<OfferingDependencyViolation>();
        for (var dependency : dependencies) {
            var range = VersionRange.parse(dependency.getVersionRange());
            if (accessibleInstances == null) {
                accessibleInstances = this.serviceInstancePersistence.getAccessible(userContext);
                accessibleInstanceIds = accessibleInstances.stream().map(ServiceInstance::getId).collect(Collectors.toSet());
            }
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
                candidates = accessibleInstances;
                where = "among the accessible service instances";
            }

            var instancesOfOffering = candidates.stream()
                    .filter(instance -> Objects.equals(instance.getServiceOfferingId(), dependency.getServiceOfferingId()))
                    .toList();
            var satisfied = instancesOfOffering.stream()
                    .map(instance -> versionNames.computeIfAbsent(instance.getServiceOfferingVersionId(), this::versionName))
                    .flatMap(Optional::stream)
                    .anyMatch(range::matches);
            if (satisfied) {
                continue;
            }
            var offeringName = this.offeringName(dependency.getServiceOfferingId());
            if (instancesOfOffering.isEmpty()) {
                violations.add(new OfferingDependencyViolation(serviceOfferingVersion.getId(), dependency,
                        OfferingDependencyViolationReason.MISSING, List.of(),
                        "Requires a service instance of '" + offeringName + "' in version " + range + " " + where
                                + ", none found"));
                continue;
            }
            // Versions of instances of other users are not told
            var visibleIds = accessibleInstanceIds;
            var visibleVersions = instancesOfOffering.stream()
                    .filter(instance -> visibleIds.contains(instance.getId()))
                    .map(instance -> versionNames.computeIfAbsent(instance.getServiceOfferingVersionId(), this::versionName))
                    .flatMap(Optional::stream)
                    .distinct()
                    .toList();
            violations.add(new OfferingDependencyViolation(serviceOfferingVersion.getId(), dependency,
                    OfferingDependencyViolationReason.VERSION_MISMATCH, visibleVersions,
                    "Requires a service instance of '" + offeringName + "' in version " + range + " " + where
                            + (visibleVersions.isEmpty()
                                ? ", found only instances in other versions"
                                : ", found only version(s) " + String.join(", ", visibleVersions))));
        }
        return violations;
    }

    /**
     * Checks the dependencies like {@link #check(ServiceOfferingVersion, UUID, UserContext)} and applies the configured
     * {@link OfferingDependencyEnforcement}: logs violations (WARN) or rejects with HTTP 409 (ENFORCE).
     *
     * @return the violations (only with WARN, ENFORCE throws if there are any)
     * @throws OfferingDependencyViolationException 409 with ENFORCE if a dependency is not fulfilled
     */
    public List<OfferingDependencyViolation> checkAndEnforce(ServiceOfferingVersion serviceOfferingVersion,
                                                             @Nullable UUID resourceId, UserContext userContext) {
        var violations = this.check(serviceOfferingVersion, resourceId, userContext);
        return this.enforce("Dependencies of service offering version " + serviceOfferingVersion + " not fulfilled: ",
                violations);
    }

    /**
     * Checks an update or rollback of {@code serviceInstance} to {@code targetVersion} in both directions:
     * <ul>
     *     <li>the dependencies of the target version, as if it were ordered on the instance's resource
     *     ({@link #check(ServiceOfferingVersion, UUID, UserContext)});</li>
     *     <li>the dependents the change would break ({@link OfferingDependencyViolationReason#BREAKS_DEPENDENT}):
     *     instances whose dependency on the instance's offering is fulfilled by the current version of the instance,
     *     not by the target version, and by no other instance of the offering in the scope of the dependency (same
     *     resource for SAME_RESOURCE, any instance for ANY). A dependent that is not fulfilled before the change is
     *     not reported, the change does not make it worse.</li>
     * </ul>
     * The dependents are not filtered by user (like SAME_RESOURCE in the forward direction): an instance of another
     * user can block the change, but only accessible dependents are named in the message.
     */
    public List<OfferingDependencyViolation> checkVersionChange(ServiceInstance serviceInstance,
                                                                ServiceOfferingVersion targetVersion,
                                                                UserContext userContext) {
        var violations = new ArrayList<>(this.check(targetVersion, serviceInstance.getResourceId(), userContext));
        violations.addAll(this.checkDependents(serviceInstance, targetVersion, userContext));
        return violations;
    }

    /**
     * {@link #checkVersionChange} with the configured {@link OfferingDependencyEnforcement}, as for ordering: logs
     * violations (WARN) or rejects with HTTP 409 (ENFORCE).
     *
     * @return the violations (only with WARN, ENFORCE throws if there are any)
     * @throws OfferingDependencyViolationException 409 with ENFORCE if a dependency would not be fulfilled
     */
    public List<OfferingDependencyViolation> checkVersionChangeAndEnforce(ServiceInstance serviceInstance,
                                                                          ServiceOfferingVersion targetVersion,
                                                                          UserContext userContext) {
        var violations = this.checkVersionChange(serviceInstance, targetVersion, userContext);
        return this.enforce("Changing service instance '" + serviceInstance.getId() + "' to version '"
                + targetVersion.getVersion() + "' violates dependencies between service offerings: ", violations);
    }

    private List<OfferingDependencyViolation> enforce(String messagePrefix, List<OfferingDependencyViolation> violations) {
        if (violations.isEmpty()) {
            return violations;
        }
        var message = messagePrefix
                + violations.stream().map(OfferingDependencyViolation::message).collect(Collectors.joining("; "));
        if (this.enforcement == OfferingDependencyEnforcement.ENFORCE) {
            throw new OfferingDependencyViolationException(message, violations);
        }
        LOG.warn(message);
        return violations;
    }

    private List<OfferingDependencyViolation> checkDependents(ServiceInstance serviceInstance,
                                                              ServiceOfferingVersion targetVersion,
                                                              UserContext userContext) {
        var currentVersion = this.versionName(serviceInstance.getServiceOfferingVersionId()).orElse(null);
        if (currentVersion == null) {
            return List.of();
        }
        List<ServiceInstance> otherInstancesOfOffering = null;
        Set<UUID> accessibleInstanceIds = null;
        var versionNames = new HashMap<UUID, Optional<String>>();
        var violations = new ArrayList<OfferingDependencyViolation>();
        for (var dependent : this.findDependents(serviceInstance.getServiceOfferingId(), targetVersion.getId())) {
            if (Boolean.TRUE.equals(dependent.satisfiedByVersion())
                    || serviceInstance.getId().equals(dependent.serviceInstanceId())) {
                continue;
            }
            var dependency = dependent.dependency();
            var sameResource = dependency.getScope() == ServiceOfferingVersionDependencyScope.SAME_RESOURCE;
            if (sameResource && !Objects.equals(dependent.resourceId(), serviceInstance.getResourceId())) {
                continue;
            }
            var range = VersionRange.parse(dependency.getVersionRange());
            if (!range.matches(currentVersion)) {
                // not fulfilled by this instance now, so the change does not break it
                continue;
            }
            if (otherInstancesOfOffering == null) {
                otherInstancesOfOffering = this.serviceInstancePersistence.getAllUnfiltered().stream()
                        .filter(instance -> Objects.equals(instance.getServiceOfferingId(), serviceInstance.getServiceOfferingId())
                                && !serviceInstance.getId().equals(instance.getId()))
                        .toList();
            }
            var fulfilledByAnother = otherInstancesOfOffering.stream()
                    .filter(instance -> !sameResource || Objects.equals(instance.getResourceId(), serviceInstance.getResourceId()))
                    .map(instance -> versionNames.computeIfAbsent(instance.getServiceOfferingVersionId(), this::versionName))
                    .flatMap(Optional::stream)
                    .anyMatch(range::matches);
            if (fulfilledByAnother) {
                continue;
            }
            if (accessibleInstanceIds == null) {
                accessibleInstanceIds = this.serviceInstancePersistence.getAccessible(userContext).stream()
                        .map(ServiceInstance::getId).collect(Collectors.toSet());
            }
            var who = accessibleInstanceIds.contains(dependent.serviceInstanceId())
                    ? "Service instance '" + dependent.serviceInstanceId() + "' of '"
                        + this.offeringName(dependent.serviceOfferingId()) + "'"
                    : "A service instance of another user";
            var where = sameResource ? "on resource '" + serviceInstance.getResourceId() + "'" : "";
            violations.add(new OfferingDependencyViolation(dependent.serviceOfferingVersionId(), dependency,
                    OfferingDependencyViolationReason.BREAKS_DEPENDENT, List.of(targetVersion.getVersion()),
                    who + " requires '" + this.offeringName(serviceInstance.getServiceOfferingId()) + "' in version "
                            + range + (where.isEmpty() ? "" : " " + where) + ", which version "
                            + targetVersion.getVersion() + " does not satisfy and no other instance does"));
        }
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
