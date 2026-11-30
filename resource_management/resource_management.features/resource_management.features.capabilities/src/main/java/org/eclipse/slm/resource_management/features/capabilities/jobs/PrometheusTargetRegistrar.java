package org.eclipse.slm.resource_management.features.capabilities.jobs;

import org.eclipse.slm.common.consul.client.ConsulClient;
import org.eclipse.slm.common.consul.client.ConsulClientFactory;
import org.eclipse.slm.common.consul.model.catalog.CatalogRegistration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;

/**
 * Registers / deregisters the Prometheus scrape target (service {@value #SERVICE_NAME}, tag {@value #TAG}) of a
 * resource in the Consul catalog. Prometheus discovers its targets via {@code consul_sd}. Before the ansible_service
 * the cc-base playbook wrote this registration itself; now the playbook only returns
 * {@code service_meta.node_exporter_port} and the resource management registers the target. This is the only place
 * where the capability job flow writes such a Consul service.
 */
@Component
public class PrometheusTargetRegistrar {

    private static final Logger LOG = LoggerFactory.getLogger(PrometheusTargetRegistrar.class);

    /** Key of {@code service_meta} (artifactData) with the port of the node exporter. */
    public static final String PORT_META_KEY = "node_exporter_port";

    public static final String SERVICE_NAME = "node_exporter";
    public static final String TAG = "prometheus";
    static final String META_RESOURCE_ID = "resource_id";
    /**
     * Deliberately not {@code capabilityId}: the capability service lookups (see
     * {@code SingleHostCapabilitiesConsulClient}) select the first service of the node with that meta key, which
     * must stay the capability service itself.
     */
    static final String META_CAPABILITY_ID = "registeredByCapabilityId";

    private final ConsulClientFactory consulClientFactory;

    public PrometheusTargetRegistrar(ConsulClientFactory consulClientFactory) {
        this.consulClientFactory = consulClientFactory;
    }

    /** Deterministic, so that a repeated install overwrites the registration. */
    static UUID serviceId(UUID resourceId) {
        return UUID.nameUUIDFromBytes((SERVICE_NAME + ":" + resourceId).getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Registers the node exporter of the resource.
     *
     * @throws IllegalArgumentException if the port is not a valid port number
     */
    public void register(UUID resourceId, UUID capabilityId, String port) {
        int portNumber;
        try {
            portNumber = Integer.parseInt(port.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Invalid " + PORT_META_KEY + " '" + port + "'");
        }
        if (portNumber < 1 || portNumber > 65535) {
            throw new IllegalArgumentException("Invalid " + PORT_META_KEY + " '" + port + "'");
        }
        var service = CatalogRegistration.Service.builder(SERVICE_NAME)
                .id(serviceId(resourceId).toString())
                .tags(java.util.List.of(TAG))
                .meta(Map.of(META_RESOURCE_ID, resourceId.toString(), META_CAPABILITY_ID, capabilityId.toString()))
                .port(portNumber)
                .build();
        this.admin().services().registerService(resourceId, service);
        LOG.info("Registered Prometheus target [service='{}', port={}] for resource [id='{}']", SERVICE_NAME, portNumber, resourceId);
    }

    /** Deregisters the node exporter registered for the capability on the resource; nothing happens if there is none. */
    public void deregister(UUID resourceId, UUID capabilityId) {
        var services = this.admin().services();
        var registered = services.getNodeServicesByNodeId(resourceId).stream()
                .filter(ns -> SERVICE_NAME.equals(ns.getServiceName()))
                .filter(ns -> ns.getMeta() != null && capabilityId.toString().equals(ns.getMeta().get(META_CAPABILITY_ID)))
                .findAny();
        if (registered.isEmpty()) {
            return;
        }
        services.removeServiceByName(resourceId, SERVICE_NAME);
        LOG.info("Deregistered Prometheus target [service='{}'] of resource [id='{}']", SERVICE_NAME, resourceId);
    }

    private ConsulClient admin() {
        return this.consulClientFactory.createAdminClient();
    }
}
