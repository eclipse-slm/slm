package org.eclipse.slm.resource_management.common.aas;

import org.eclipse.digitaltwin.aas4j.v3.model.SubmodelDescriptor;
import org.eclipse.slm.aas.server.remote.internal.HostTrust;

import java.net.URI;
import java.util.Arrays;
import java.util.List;

/**
 * The hosts that may get the token of this service: the own one and {@code slm.aas.remote.trusted-hosts}, with the
 * same rules as for the submodels passed on to users ({@code host}, {@code host:port} or {@code *.host}; a port has to
 * match if one is given). The URLs of submodels come from the registry, so they must be checked before a token is sent.
 */
public final class TrustedHosts {

    private final HostTrust trust;

    public TrustedHosts(String deploymentUrl, String... trustedHosts) {
        this.trust = HostTrust.of(Arrays.stream(
                        ResourcesAasConfiguration.withHostOf(URI.create(deploymentUrl), trustedHosts))
                .map(String::strip).filter(host -> !host.isEmpty()).toList());
    }

    /** Whether every endpoint is on a trusted host: the client chooses one of them. */
    public boolean trusts(SubmodelDescriptor descriptor) {
        var endpoints = descriptor.getEndpoints() == null
                ? List.<org.eclipse.digitaltwin.aas4j.v3.model.Endpoint>of() : descriptor.getEndpoints();
        return !endpoints.isEmpty() && endpoints.stream().allMatch(endpoint ->
                endpoint.getProtocolInformation() != null && this.trusts(endpoint.getProtocolInformation().getHref()));
    }

    private boolean trusts(String url) {
        try {
            return url != null && this.trust.matches(URI.create(url.strip()));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
