package org.eclipse.slm.resource_management.common.execution_targets;

import org.eclipse.slm.common.consul.client.ConsulClientFactory;
import org.eclipse.slm.common.consul.client.auth.ConsulJwtAuthentication;
import org.springframework.stereotype.Component;

/** Consul-backed {@link ExecutionTargetsLookupsFactory}: one Consul client (one JWT login) per request. */
@Component
public class ConsulExecutionTargetsLookupsFactory implements ExecutionTargetsLookupsFactory {

    private final ConsulClientFactory consulClientFactory;

    public ConsulExecutionTargetsLookupsFactory(ConsulClientFactory consulClientFactory) {
        this.consulClientFactory = consulClientFactory;
    }

    @Override
    public ExecutionTargetsResolver.Lookups create(String jwt) {
        var consulClient = this.consulClientFactory.create(
                new ConsulJwtAuthentication(this.consulClientFactory.getConsulUrl(), jwt));
        return ConsulExecutionTargetsLookups.from(consulClient);
    }
}
