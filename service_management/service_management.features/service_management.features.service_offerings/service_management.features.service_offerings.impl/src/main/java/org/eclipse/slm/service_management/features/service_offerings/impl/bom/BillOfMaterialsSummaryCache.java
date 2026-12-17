package org.eclipse.slm.service_management.features.service_offerings.impl.bom;

import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions.ServiceOfferingVersionBillOfMaterialsJpaRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Parsed bills of materials ({@link CycloneDxBom.Summary}) of service offering versions, so the BillOfMaterials
 * submodel does not parse a document of several MB on every request. Holds the most recently used ones; an entry is
 * dropped when the bill of materials of its version is set, removed or the version is deleted
 * ({@link #invalidate(UUID)}).
 */
@Component
public class BillOfMaterialsSummaryCache {

    static final int MAX_ENTRIES = 64;

    private final ServiceOfferingVersionBillOfMaterialsJpaRepository billOfMaterialsRepository;

    private final int maxComponents;

    private final Map<UUID, CycloneDxBom.Summary> summaries = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<UUID, CycloneDxBom.Summary> eldest) {
            return size() > MAX_ENTRIES;
        }
    };

    /** Counts invalidations, a summary parsed while one happened is not cached (it may be from the old document) */
    private long generation;

    public BillOfMaterialsSummaryCache(ServiceOfferingVersionBillOfMaterialsJpaRepository billOfMaterialsRepository,
                                       @Value("${service-management.bill-of-materials.aas.max-components:2000}")
                                       int maxComponents) {
        this.billOfMaterialsRepository = billOfMaterialsRepository;
        this.maxComponents = maxComponents;
    }

    /** Most components the summaries (and so the BillOfMaterials submodel) contain */
    public int getMaxComponents() {
        return maxComponents;
    }

    /**
     * The summary of the bill of materials of a version, empty if it has none.
     *
     * @throws org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.InvalidBillOfMaterialsException
     *         if the stored document is invalid (only for data written around the API)
     */
    public Optional<CycloneDxBom.Summary> get(UUID serviceOfferingVersionId) {
        long generationBefore;
        synchronized (this) {
            var cached = this.summaries.get(serviceOfferingVersionId);
            if (cached != null) {
                return Optional.of(cached);
            }
            generationBefore = this.generation;
        }
        var content = this.billOfMaterialsRepository.findContentByServiceOfferingVersionId(serviceOfferingVersionId);
        if (content.isEmpty()) {
            return Optional.empty();
        }
        var summary = CycloneDxBom.parse(content.get()).summary(this.maxComponents);
        synchronized (this) {
            if (this.generation == generationBefore) {
                this.summaries.put(serviceOfferingVersionId, summary);
            }
        }
        return Optional.of(summary);
    }

    public synchronized void invalidate(UUID serviceOfferingVersionId) {
        this.generation++;
        this.summaries.remove(serviceOfferingVersionId);
    }
}
