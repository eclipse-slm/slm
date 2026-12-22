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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
        return this.check(serviceOfferingVersion, resourceId, userContext, null);
    }

    /**
     * @param visibleInstanceIds instances whose versions may be told, null: those {@code userContext} can access
     */
    private List<OfferingDependencyViolation> check(ServiceOfferingVersion serviceOfferingVersion,
                                                    @Nullable UUID resourceId, UserContext userContext,
                                                    @Nullable Set<UUID> visibleInstanceIds) {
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
            var visibleIds = visibleInstanceIds != null ? visibleInstanceIds : accessibleInstanceIds;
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
     * {@link #checkAndEnforce} run by the SLM itself on behalf of a user whose rights are not known here (a job that
     * waited for its production window): the instances are those {@code systemContext} sees, but the violations tell
     * no instance versions (as for instances the user can not access).
     */
    public List<OfferingDependencyViolation> checkAndEnforceOnBehalf(ServiceOfferingVersion serviceOfferingVersion,
                                                                     @Nullable UUID resourceId,
                                                                     UserContext systemContext) {
        var violations = this.check(serviceOfferingVersion, resourceId, systemContext, Set.of());
        return this.enforce("Dependencies of service offering version " + serviceOfferingVersion + " not fulfilled: ",
                violations);
    }

    /**
     * Checks an update or rollback of {@code serviceInstance} to {@code targetVersion} in both directions:
     * <ul>
     *     <li>the dependencies of the target version, as if it were ordered on the instance's resource
     *     ({@link #check(ServiceOfferingVersion, UUID, UserContext)});</li>
     *     <li>the dependents the change would break ({@link #checkDependentsAfter}).</li>
     * </ul>
     */
    public List<OfferingDependencyViolation> checkVersionChange(ServiceInstance serviceInstance,
                                                                ServiceOfferingVersion targetVersion,
                                                                UserContext userContext) {
        return this.checkVersionChange(serviceInstance, targetVersion, userContext, null);
    }

    private List<OfferingDependencyViolation> checkVersionChange(ServiceInstance serviceInstance,
                                                                 ServiceOfferingVersion targetVersion,
                                                                 UserContext userContext,
                                                                 @Nullable Set<UUID> visibleInstanceIds) {
        var violations = new ArrayList<>(this.check(targetVersion, serviceInstance.getResourceId(), userContext,
                visibleInstanceIds));
        violations.addAll(this.checkDependentsAfter(serviceInstance.getServiceOfferingId(),
                        wrap(Map.of(serviceInstance.getId(), targetVersion)), userContext, visibleInstanceIds)
                .getOrDefault(serviceInstance.getId(), List.of()));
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
        return this.enforceVersionChange(serviceInstance, targetVersion,
                this.checkVersionChange(serviceInstance, targetVersion, userContext, null));
    }

    /**
     * {@link #checkVersionChangeAndEnforce} run by the SLM itself on behalf of a user whose rights are not known here
     * (a job that waited for its production window): the instances are those {@code systemContext} sees, but the
     * violations name no instance and tell no versions of other instances, as for instances the user can not access.
     */
    public List<OfferingDependencyViolation> checkVersionChangeAndEnforceOnBehalf(ServiceInstance serviceInstance,
                                                                                  ServiceOfferingVersion targetVersion,
                                                                                  UserContext systemContext) {
        return this.enforceVersionChange(serviceInstance, targetVersion,
                this.checkVersionChange(serviceInstance, targetVersion, systemContext, Set.of()));
    }

    private List<OfferingDependencyViolation> enforceVersionChange(ServiceInstance serviceInstance,
                                                                   ServiceOfferingVersion targetVersion,
                                                                   List<OfferingDependencyViolation> violations) {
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

    /**
     * The dependents ({@link OfferingDependencyViolationReason#BREAKS_DEPENDENT}) that are fulfilled now by
     * {@code serviceInstance} and would no longer be fulfilled once it is undeployed (e.g. a model server that an
     * agent needs). A dependent that another instance in scope still fulfils, or that is not fulfilled now, is not
     * reported. Dependents of other users are not named, see {@link #checkDependentsAfter}.
     */
    public List<OfferingDependencyViolation> checkRemoval(ServiceInstance serviceInstance, UserContext userContext) {
        return this.checkRemoval(serviceInstance, userContext, null);
    }

    private List<OfferingDependencyViolation> checkRemoval(ServiceInstance serviceInstance, UserContext userContext,
                                                           @Nullable Set<UUID> visibleInstanceIds) {
        var removal = new LinkedHashMap<UUID, Optional<ServiceOfferingVersion>>();
        removal.put(serviceInstance.getId(), Optional.empty());
        return this.checkDependentsAfter(serviceInstance.getServiceOfferingId(), removal, userContext, visibleInstanceIds)
                .getOrDefault(serviceInstance.getId(), List.of());
    }

    /**
     * {@link #checkRemoval} with the configured {@link OfferingDependencyEnforcement}: logs violations (WARN) or
     * rejects with HTTP 409 (ENFORCE).
     */
    public List<OfferingDependencyViolation> checkRemovalAndEnforce(ServiceInstance serviceInstance,
                                                                    UserContext userContext) {
        return this.enforceRemoval(serviceInstance, this.checkRemoval(serviceInstance, userContext, null));
    }

    /** {@link #checkRemovalAndEnforce} run by the SLM itself, see {@link #checkVersionChangeAndEnforceOnBehalf}. */
    public List<OfferingDependencyViolation> checkRemovalAndEnforceOnBehalf(ServiceInstance serviceInstance,
                                                                            UserContext systemContext) {
        return this.enforceRemoval(serviceInstance, this.checkRemoval(serviceInstance, systemContext, Set.of()));
    }

    private List<OfferingDependencyViolation> enforceRemoval(ServiceInstance serviceInstance,
                                                             List<OfferingDependencyViolation> violations) {
        return this.enforce("Undeploying service instance '" + serviceInstance.getId()
                + "' violates dependencies between service offerings: ", violations);
    }

    /**
     * Reverse direction for a change of several instances of one service offering at once (e.g. a rollout): the
     * dependents ({@link OfferingDependencyViolationReason#BREAKS_DEPENDENT}) that are fulfilled now and would no longer
     * be fulfilled once all {@code changes} are done. A dependency counts as fulfilled if an instance of the offering in
     * its scope (same resource for SAME_RESOURCE, any instance for ANY) runs a matching version; after the changes the
     * changed instances count with their target versions. A dependent that is not fulfilled before is not reported,
     * the change does not make it worse.
     *
     * <p>Each broken dependent is reported at every changed instance that fulfils it now and would not afterwards;
     * leaving out these changes keeps the dependent fulfilled. The dependents are not filtered by user (like
     * SAME_RESOURCE in the forward direction), but only dependents the user can access are named: for the others the
     * violation has no version id and no dependency.
     *
     * @param serviceOfferingId offering of the changed instances
     * @param changes           target version per changed instance (id)
     * @return the violations per changed instance (id), only instances with violations
     */
    public Map<UUID, List<OfferingDependencyViolation>> checkDependentsAfter(UUID serviceOfferingId,
                                                                            Map<UUID, ServiceOfferingVersion> changes,
                                                                            UserContext userContext) {
        return this.checkDependentsAfter(serviceOfferingId, wrap(changes), userContext, null);
    }

    private static Map<UUID, Optional<ServiceOfferingVersion>> wrap(Map<UUID, ServiceOfferingVersion> changes) {
        var wrapped = new LinkedHashMap<UUID, Optional<ServiceOfferingVersion>>();
        changes.forEach((id, version) -> wrapped.put(id, Optional.of(version)));
        return wrapped;
    }

    /**
     * Core of {@link #checkDependentsAfter(UUID, Map, UserContext)}; an empty value in {@code changes} means the
     * instance is removed (undeployed), not changed to another version.
     */
    private Map<UUID, List<OfferingDependencyViolation>> checkDependentsAfter(UUID serviceOfferingId,
                                                                             Map<UUID, Optional<ServiceOfferingVersion>> changes,
                                                                             UserContext userContext,
                                                                             @Nullable Set<UUID> visibleInstanceIds) {
        var result = new LinkedHashMap<UUID, List<OfferingDependencyViolation>>();
        if (changes.isEmpty()) {
            return result;
        }
        var dependents = this.findDependents(serviceOfferingId, null).stream()
                .filter(dependent -> !changes.containsKey(dependent.serviceInstanceId()))
                .toList();
        if (dependents.isEmpty()) {
            return result;
        }
        var instancesOfOffering = this.serviceInstancePersistence.getAllUnfiltered().stream()
                .filter(instance -> Objects.equals(instance.getServiceOfferingId(), serviceOfferingId))
                .toList();
        var versionNames = new HashMap<UUID, Optional<String>>();
        Set<UUID> visibleIds = visibleInstanceIds;
        var offeringName = this.offeringName(serviceOfferingId);
        for (var dependent : dependents) {
            var dependency = dependent.dependency();
            var sameResource = dependency.getScope() == ServiceOfferingVersionDependencyScope.SAME_RESOURCE;
            var range = VersionRange.parse(dependency.getVersionRange());
            var inScope = instancesOfOffering.stream()
                    .filter(instance -> !sameResource || Objects.equals(instance.getResourceId(), dependent.resourceId()))
                    .toList();
            var fulfilledBefore = inScope.stream()
                    .map(instance -> versionNames.computeIfAbsent(instance.getServiceOfferingVersionId(), this::versionName))
                    .flatMap(Optional::stream)
                    .anyMatch(range::matches);
            if (!fulfilledBefore) {
                continue;
            }
            var fulfilledAfter = inScope.stream()
                    .map(instance -> changes.containsKey(instance.getId())
                            ? changes.get(instance.getId()).flatMap(change -> Optional.ofNullable(change.getVersion()))
                            : versionNames.computeIfAbsent(instance.getServiceOfferingVersionId(), this::versionName))
                    .flatMap(Optional::stream)
                    .anyMatch(range::matches);
            if (fulfilledAfter) {
                continue;
            }
            if (visibleIds == null) {
                visibleIds = this.serviceInstancePersistence.getAccessible(userContext).stream()
                        .map(ServiceInstance::getId).collect(Collectors.toSet());
            }
            var visible = visibleIds.contains(dependent.serviceInstanceId());
            for (var instance : inScope) {
                var change = changes.get(instance.getId());
                if (change == null) {
                    continue;
                }
                var target = change.orElse(null);
                var currentFulfils = versionNames.computeIfAbsent(instance.getServiceOfferingVersionId(), this::versionName)
                        .map(range::matches).orElse(false);
                if (!currentFulfils || (target != null && target.getVersion() != null && range.matches(target.getVersion()))) {
                    continue;
                }
                var where = sameResource ? " on resource '" + dependent.resourceId() + "'" : "";
                if (target == null) {
                    var removal = visible
                            ? new OfferingDependencyViolation(dependent.serviceOfferingVersionId(), dependency,
                                OfferingDependencyViolationReason.BREAKS_DEPENDENT, List.of(),
                                "Service instance '" + dependent.serviceInstanceId() + "' of '"
                                        + this.offeringName(dependent.serviceOfferingId()) + "' requires '"
                                        + offeringName + "' in version " + range + where
                                        + ", which would no longer be running after the undeployment and no other"
                                        + " instance does")
                            : new OfferingDependencyViolation(null, null,
                                OfferingDependencyViolationReason.BREAKS_DEPENDENT, List.of(),
                                "A service instance you can not access depends on '" + offeringName + "'" + where
                                        + " which would no longer be running after the undeployment");
                    result.computeIfAbsent(instance.getId(), id -> new ArrayList<>()).add(removal);
                    continue;
                }
                // a version without name matches no range; it is not told
                var targetVersions = target.getVersion() == null ? List.<String>of() : List.of(target.getVersion());
                var targetLabel = target.getVersion() == null ? "'" + target.getId() + "'" : target.getVersion();
                var violation = visible
                        ? new OfferingDependencyViolation(dependent.serviceOfferingVersionId(), dependency,
                            OfferingDependencyViolationReason.BREAKS_DEPENDENT, targetVersions,
                            "Service instance '" + dependent.serviceInstanceId() + "' of '"
                                    + this.offeringName(dependent.serviceOfferingId()) + "' requires '" + offeringName
                                    + "' in version " + range + where + ", which version " + targetLabel
                                    + " does not satisfy and no other instance does")
                        : new OfferingDependencyViolation(null, null,
                            OfferingDependencyViolationReason.BREAKS_DEPENDENT, targetVersions,
                            "A service instance you can not access depends on '" + offeringName + "'" + where
                                    + " in a version that would no longer run after the change to version "
                                    + targetLabel);
                result.computeIfAbsent(instance.getId(), id -> new ArrayList<>()).add(violation);
            }
        }
        return result;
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
