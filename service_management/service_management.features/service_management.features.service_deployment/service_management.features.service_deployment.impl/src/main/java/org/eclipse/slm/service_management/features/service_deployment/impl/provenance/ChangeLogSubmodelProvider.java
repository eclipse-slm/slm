package org.eclipse.slm.service_management.features.service_deployment.impl.provenance;

import org.eclipse.digitaltwin.aas4j.v3.model.Submodel;
import org.eclipse.slm.aas.server.core.provider.RequestContext;
import org.eclipse.slm.aas.server.core.provider.TypedSubmodelProvider;
import org.eclipse.slm.service_management.features.service_deployment.api.provenance.ChangeLogService;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

import org.eclipse.slm.service_management.features.service_deployment.api.provenance.StoredChangeLogEntry;
import java.util.UUID;

/**
 * Serves the change log submodel of a service instance, generated from the database. Read only: the SDK offers no
 * write path for a plain {@code SubmodelProvider}, so the log can only be extended through {@link ChangeLogService}.
 */
@Component
public class ChangeLogSubmodelProvider extends TypedSubmodelProvider<UUID> {

    private final ChangeLogService changeLogService;
    private final InstanceProvenanceService provenance;
    private final ChangeLogProperties properties;
    private final java.time.Clock clock;
    /** Last successful verification per instance: valid as long as the log has the same size and head. */
    private final java.util.concurrent.ConcurrentHashMap<UUID, Verified> verified = new java.util.concurrent.ConcurrentHashMap<>();

    private record Verified(long count, String headHash, java.time.Instant at) {}

    @org.springframework.beans.factory.annotation.Autowired
    public ChangeLogSubmodelProvider(ChangeLogService changeLogService, InstanceProvenanceService provenance,
                                     ChangeLogProperties properties) {
        this(changeLogService, provenance, properties, java.time.Clock.systemUTC());
    }

    ChangeLogSubmodelProvider(ChangeLogService changeLogService, InstanceProvenanceService provenance,
                              ChangeLogProperties properties, java.time.Clock clock) {
        super(ChangeLogSubmodel.SUBMODEL_ID_PREFIX);
        this.changeLogService = changeLogService;
        this.provenance = provenance;
        this.properties = properties;
        this.clock = clock;
    }

    @Override
    protected Optional<UUID> parseKey(String rest) {
        try { return Optional.of(UUID.fromString(rest)); } catch (IllegalArgumentException e) { return Optional.empty(); }
    }

    @Override
    protected String formatKey(UUID key) { return key.toString(); }

    @Override
    protected Optional<Submodel> generate(UUID serviceInstanceId, RequestContext ctx) {
        if (!provenance.canRead(serviceInstanceId, ctx.principal().orElse(null))) {
            return Optional.empty();
        }
        var latest = new java.util.ArrayList<>(changeLogService.getLatest(serviceInstanceId, null, properties.getSubmodelEntries()));
        java.util.Collections.reverse(latest);
        long total = changeLogService.count(serviceInstanceId);
        var state = provenance.find(serviceInstanceId).map(p -> p.getState()).orElse("UNKNOWN");
        return Optional.of(new ChangeLogSubmodel(serviceInstanceId, latest, total, chainValid(serviceInstanceId, total, latest), state));
    }

    /** Only a valid chain is cached: a broken one is recomputed on every read, so a repair shows up at once. */
    private boolean chainValid(UUID serviceInstanceId, long total, List<StoredChangeLogEntry> latest) {
        var ttl = properties.getChainValidCache();
        var head = latest.isEmpty() ? null : latest.get(latest.size() - 1).getHash();
        var cached = verified.get(serviceInstanceId);
        var now = clock.instant();
        if (!ttl.isZero() && cached != null && cached.count() == total && java.util.Objects.equals(cached.headHash(), head)
                && now.isBefore(cached.at().plus(ttl))) {
            return true;
        }
        boolean valid = changeLogService.verify(serviceInstanceId);
        if (valid && !ttl.isZero()) verified.put(serviceInstanceId, new Verified(total, head, now)); else verified.remove(serviceInstanceId);
        return valid;
    }
}
