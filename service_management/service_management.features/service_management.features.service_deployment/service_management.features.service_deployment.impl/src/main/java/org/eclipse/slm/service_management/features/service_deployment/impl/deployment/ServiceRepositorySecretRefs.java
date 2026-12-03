package org.eclipse.slm.service_management.features.service_deployment.impl.deployment;

import org.eclipse.slm.ansible_service.api.model.NamedSecretRef;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersion;

import java.util.ArrayList;
import java.util.List;

/**
 * Secret references for the docker registries (service repositories) of a service offering version. The
 * credentials stay in Vault ({@value #ENGINE}, path {@code vendor_<vendorId>/<repositoryId>}); the ansible_service
 * reads them and exposes them to the playbook as {@code slm_secrets.refs.docker_registry_<i>} with the keys
 * {@code address}, {@code username} and {@code password}.
 */
public final class ServiceRepositorySecretRefs {

    /** Vault KV engine of the service repositories (see ServiceRepositoryHandler). */
    public static final String ENGINE = "service-repositories";

    /** Prefix of the ref names; playbooks select the registries by this prefix. */
    public static final String NAME_PREFIX = "docker_registry_";

    private ServiceRepositorySecretRefs() {
    }

    public static List<NamedSecretRef> of(ServiceOfferingVersion serviceOfferingVersion) {
        var refs = new ArrayList<NamedSecretRef>();
        var repositories = serviceOfferingVersion.getServiceRepositories();
        if (repositories == null || repositories.isEmpty()) {
            return refs;
        }
        var vendorId = serviceOfferingVersion.getServiceOffering().getServiceVendor().getId();
        var index = 0;
        for (var repositoryId : repositories) {
            refs.add(new NamedSecretRef(NAME_PREFIX + index++, ENGINE, "vendor_" + vendorId + "/" + repositoryId));
        }
        return refs;
    }
}
