package org.eclipse.slm.resource_management.common.aas;

import org.eclipse.slm.aas.clients.core.http.AasClientConfig;
import org.eclipse.slm.aas.clients.shellregistry.AasRegistryClientFactory;
import org.eclipse.slm.aas.clients.shellrepository.AasRepositoryClientFactory;
import org.eclipse.slm.aas.clients.submodelregistry.SubmodelRegistryClientFactory;
import org.eclipse.slm.aas.core.version.ApiVersion;
import org.eclipse.slm.aas.server.core.endpoint.AasEndpoint;
import org.eclipse.slm.aas.server.core.endpoint.ListErrorPolicy;
import org.eclipse.slm.aas.server.remote.RegistrySynchronizer;
import org.eclipse.slm.aas.server.remote.RemoteSubmodelProvider;
import org.eclipse.slm.resource_management.common.aas.submodels.aid.AidSubmodelProvider;
import org.eclipse.slm.resource_management.common.aas.submodels.deviceinfo.DeviceInfoSubmodelProvider;
import org.eclipse.slm.resource_management.common.aas.submodels.location.LocationSubmodelProvider;
import org.eclipse.slm.resource_management.common.resource_types.aas.shells.ResourceTypesAas;
import org.eclipse.slm.resource_management.common.resource_types.aas.shells.ResourceTypesShellProvider;
import org.eclipse.slm.resource_management.common.resource_types.aas.submodels.ResourceTypeSubmodelProvider;
import org.eclipse.slm.resource_management.common.resources.ResourceJpaRepository;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.convert.DurationStyle;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.net.URI;
import java.util.Arrays;
import java.util.Set;
import java.time.Duration;
import java.time.Clock;
import java.util.LinkedHashSet;

/**
 * The AAS API of the Resource Management: one endpoint for the resources and one for the resource types. Both speak
 * API version V3.0 like the old controllers and the BaSyx servers of the SLM stack.
 */
@Configuration
public class ResourcesAasConfiguration {

    public static final String RESOURCES_BASE_PATH = "/resources";

    public static final String RESOURCE_TYPES_BASE_PATH = "/resources/types";

    /**
     * {@code /resources/shells/{aasId}}, {@code /resources/submodels/{id}} and the superpaths below the shells. The
     * submodels registered by other services for a resource shell are read from their servers.
     */
    @Bean
    public AasEndpoint resourcesEndpoint(ResourceShellProvider shells,
                                         DeviceInfoSubmodelProvider deviceInfo,
                                         AidSubmodelProvider aid,
                                         LocationSubmodelProvider location,
                                         RemoteSubmodelProvider remoteSubmodels) {
        return AasEndpoint.builder(RESOURCES_BASE_PATH)
                .apiVersion(ApiVersion.V3_0)
                .shells(shells)
                .submodels(deviceInfo, aid, location, remoteSubmodels)   // remote last: it claims every id the others leave
                .listErrors(ListErrorPolicy.SKIP_AND_LOG)
                .build();
    }

    /** The AAS Service {@code /resources/types/aas} with the resource type submodels below it. */
    @Bean
    public AasEndpoint resourceTypesEndpoint(ResourceTypesShellProvider shells,
                                             ResourceTypeSubmodelProvider submodels) {
        return AasEndpoint.builder(RESOURCE_TYPES_BASE_PATH)
                .apiVersion(ApiVersion.V3_0)
                .shells(shells)
                .shellRepository(false)
                .aasService(ResourceTypesAas.RESOURCE_TYPE_AAS_ID)
                .submodels(submodels)
                .build();
    }

    /**
     * Reads the submodels of other servers that belong to a resource shell: those the AAS Registry lists for it and
     * those the shell in the AAS Repository references (the SLM registers submodels only in the Submodel Registry
     * and references them from the shell there). The caller's token is only forwarded to the trusted hosts
     * (comma-separated {@code host} or {@code host:port}): the configured ones and the host of the external URL of
     * the Resource Management, under which the services of the stack register their submodels. The stack runs
     * internally over http. It is also forwarded to the submodels the resources serve themselves (the
     * self-description service): URLs on a port of {@code slm.aas.remote.resource-ports} (default 48048) whose host
     * is the IP address or host name of a resource. Remote reads time out after {@code slm.aas.remote.connect-timeout}
     * and {@code slm.aas.remote.read-timeout} (see {@link #remoteClientConfig}). At most
     * {@code slm.aas.remote.max-concurrent-reads} (default 16, 0: unbounded) remote reads run at once; another read
     * waits up to {@code slm.aas.remote.read-queue-timeout} (default 5 s) and then fails with 503. A remote server
     * that is down or does not answer in time is answered with 502.
     */
    @Bean
    public RemoteSubmodelProvider remoteSubmodels(AasRegistryClientFactory aasRegistryClientFactory,
                                                  AasRepositoryClientFactory aasRepositoryClientFactory,
                                                  SubmodelRegistryClientFactory submodelRegistryClientFactory,
                                                  @Value("${slm.aas.remote.trusted-hosts:aas-environment,resource-self-description-service}")
                                                  String[] trustedHosts,
                                                  @Value("${deployment.url}") String deploymentUrl,
                                                  ResourceJpaRepository resources,
                                                  @Value("${slm.aas.remote.resource-ports:48048}") Set<Integer> resourcePorts,
                                                  @Value("${slm.aas.remote.connect-timeout:3s}") String connectTimeout,
                                                  @Value("${slm.aas.remote.read-timeout:10s}") String readTimeout,
                                                  @Value("${slm.aas.remote.max-concurrent-reads:16}") int maxConcurrentReads,
                                                  @Value("${slm.aas.remote.read-queue-timeout:5s}") String readQueueTimeout) {
        var deployment = URI.create(deploymentUrl);
        return RemoteSubmodelProvider.builder()
                .aasRegistry(AasClientSupport.aasRegistryClient(aasRegistryClientFactory))
                .shellRepository(AasClientSupport.aasRepositoryClient(aasRepositoryClientFactory))
                .submodelRegistry(AasClientSupport.submodelRegistryClient(submodelRegistryClientFactory))
                .trustedHosts(withHostOf(deployment, trustedHosts))
                .trustedHref(new ResourceHostTrust(resources, resourcePorts, Duration.ofSeconds(30), Clock.systemUTC()))
                .selfUrls(deployment)
                .allowInsecureHttp()
                .clientConfig(remoteClientConfig(DurationStyle.detectAndParse(connectTimeout),
                        DurationStyle.detectAndParse(readTimeout)))
                .maxConcurrentReads(maxConcurrentReads)
                .readQueueTimeout(DurationStyle.detectAndParse(readQueueTimeout))
                .build();
    }

    /**
     * Timeouts of the clients of the remote submodel servers ({@code slm.aas.remote.connect-timeout}, default 3 s, and
     * {@code slm.aas.remote.read-timeout}, default 10 s; the SDK default of 60 s would let a slow server block the
     * request threads). Base URL and profile selection are not used by the provider, API version V3.0 is assumed for
     * endpoints that name none.
     */
    static AasClientConfig remoteClientConfig(Duration connectTimeout, Duration readTimeout) {
        return new AasClientConfig("http://remote", null, false, connectTimeout, readTimeout,
                AasClientSupport.API_VERSION, null);
    }

    /** The trusted hosts plus the host of the URL, if it has one. */
    static String[] withHostOf(URI url, String[] trustedHosts) {
        var hosts = new LinkedHashSet<>(Arrays.asList(trustedHosts));
        if (url.getHost() != null) {
            hosts.add(url.getHost());
        }
        return hosts.toArray(String[]::new);
    }

    /** Registers the resource types shell and submodels in the registries (replaces the former registrar). */
    @Bean
    public RegistrySynchronizer resourceTypesRegistration(@Qualifier("resourceTypesEndpoint") AasEndpoint resourceTypesEndpoint,
                                                          AasRegistryClientFactory aasRegistryClientFactory,
                                                          SubmodelRegistryClientFactory submodelRegistryClientFactory,
                                                          @Value("${deployment.url}") String deploymentUrl) {
        return RegistrySynchronizer.builder(resourceTypesEndpoint)
                .aasRegistry(AasClientSupport.aasRegistryClient(aasRegistryClientFactory))
                .submodelRegistry(AasClientSupport.submodelRegistryClient(submodelRegistryClientFactory))
                .externalBaseUrl(URI.create(deploymentUrl))
                .build();
    }
}
