package org.eclipse.slm.resource_management.common.aas.submodels.aid;

import org.eclipse.digitaltwin.aas4j.v3.model.Submodel;
import org.eclipse.slm.aas.submodeltemplates.aid.AidInterfaceSpec;
import org.eclipse.slm.aas.submodeltemplates.aid.AidSubmodelBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.eclipse.slm.aas.server.core.provider.RequestContext;
import org.eclipse.slm.aas.server.core.provider.TypedSubmodelProvider;
import org.eclipse.slm.resource_management.common.aas.ResourceAccess;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Serves the Asset Interfaces Description of every resource that runs services with reported interfaces (id
 * {@code AssetInterfacesDescription-<resource id>}), generated on each request from the database. No interfaces: no
 * submodel (404). The interfaces come from all {@link ResourceServiceInterfaces} (capability services, interfaces entered
 * at the resource).
 *
 * <p>Readable by whoever may see the resource, and by service accounts with the realm role
 * {@value ResourceAccess#ROLE_RESOURCE_READER} (prometheus-aas).
 */
@Component
public class AidSubmodelProvider extends TypedSubmodelProvider<UUID> {

    private static final Logger LOG = LoggerFactory.getLogger(AidSubmodelProvider.class);

    public static final String ID_SHORT = "AssetInterfacesDescription";
    public static final String ID_PREFIX = ID_SHORT + "-";

    private final ResourceAccess resources;
    private final ObjectProvider<ResourceServiceInterfaces> interfaces;
    /** Resources with interfaces, for {@link #submodelIdsOf}: kept up to date by {@link AidPublication}. */
    private final Set<UUID> withInterfaces = ConcurrentHashMap.newKeySet();

    public AidSubmodelProvider(ResourceAccess resources, ObjectProvider<ResourceServiceInterfaces> interfaces) {
        super(ID_PREFIX);
        this.resources = resources;
        this.interfaces = interfaces;
    }

    /** The submodel id of the resource's AID. */
    public static String submodelIdOf(UUID resourceId) {
        return ID_PREFIX + resourceId;
    }

    @Override
    protected Optional<UUID> parseKey(String rest) {
        try {
            return Optional.of(UUID.fromString(rest));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    @Override
    protected String formatKey(UUID resourceId) {
        return resourceId.toString();
    }

    @Override
    protected Optional<Submodel> generate(UUID resourceId, RequestContext ctx) {
        if (!resources.mayReadAas(resourceId)) {
            return Optional.empty();
        }
        return build(resourceId);
    }

    /** The AID of the resource without access check (for publishing); empty if it has no interfaces. */
    public Optional<Submodel> build(UUID resourceId) {
        var specs = new ArrayList<AidInterfaceSpec>();
        var idShorts = new HashSet<String>();
        interfaces.orderedStream().forEach(source -> {
            for (var spec : source.interfacesOf(resourceId)) {
                if (idShorts.add(spec.idShort())) {
                    specs.add(spec);
                } else {
                    LOG.warn("Resource [id='{}']: interface '{}' is reported twice, only the first is described",
                            resourceId, spec.idShort());
                }
            }
        });
        if (specs.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(AidSubmodelBuilder.build(submodelIdOf(resourceId), specs));
    }

    @Override
    public List<String> submodelIdsOf(String shellId, RequestContext ctx) {
        return ResourceAccess.resourceId(shellId).filter(withInterfaces::contains).map(this::submodelId).stream().toList();
    }

    /** The resources that have interfaces right now, from the database. */
    public Set<UUID> resourcesWithInterfaces() {
        var result = new HashSet<UUID>();
        interfaces.orderedStream().forEach(source -> result.addAll(source.resourcesWithInterfaces()));
        return result;
    }

    void setHasInterfaces(UUID resourceId, boolean has) {
        if (has) {
            withInterfaces.add(resourceId);
        } else {
            withInterfaces.remove(resourceId);
        }
    }

    boolean hasInterfaces(UUID resourceId) {
        return withInterfaces.contains(resourceId);
    }
}
