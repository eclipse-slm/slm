package org.eclipse.slm.resource_management.features.profiler.jobs;

import org.eclipse.digitaltwin.aas4j.v3.dataformat.core.DeserializationException;
import org.eclipse.digitaltwin.aas4j.v3.dataformat.json.JsonDeserializer;
import org.eclipse.digitaltwin.aas4j.v3.model.Submodel;
import org.eclipse.slm.ansible_service.api.messaging.AnsibleJobEventMessage;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus;
import org.eclipse.slm.ansible_service.service.client.events.AnsibleJobEventHandler;
import org.eclipse.slm.resource_management.common.aas.ResourcesSubmodelManager;
import org.eclipse.slm.resource_management.common.target_runtime.TargetRuntimeService;
import org.eclipse.slm.resource_management.common.target_runtime.TargetRuntimeSubmodel;
import org.eclipse.slm.resource_management.features.profiler.ProfilerService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Stores the results of profiler jobs (correlation type {@link ProfilerService#CORRELATION_TYPE}, id
 * {@code <profilerId>:<resourceId>}).
 *
 * <p>A profiler playbook returns its results with {@code set_stats} as
 * {@code profiler_submodels: {"<resourceId>": [<submodel>, ...]}}, every submodel in the AAS V3 JSON format. Only
 * submodels of the job's resource are accepted, and only if their id is {@code <idShort>-<resourceId>} and the idShort
 * is not one of the submodels Resource Management maintains itself
 * ({@link ResourcesSubmodelManager#PLATFORM_SUBMODEL_ID_SHORTS}). Accepted submodels are created or replaced in the
 * submodel repository and referenced from the AAS of the resource. Everything else is logged and ignored, as are
 * failed jobs (their previous results stay).
 *
 * <p>Idempotent: only final statuses are processed, and storing the same submodel again replaces it with itself.
 */
@Component
public class ProfilerJobEventHandler implements AnsibleJobEventHandler {

    private static final Logger LOG = LoggerFactory.getLogger(ProfilerJobEventHandler.class);

    /** Key of {@code artifactData} with the submodels per resource. */
    public static final String ARTIFACT_SUBMODELS = "profiler_submodels";

    private final ResourcesSubmodelManager resourcesSubmodelManager;
    /** Only converts the (already parsed) artifactData entries to JSON trees for the AAS deserializer. */
    private final JsonMapper objectMapper = JsonMapper.builder().build();
    private final JsonDeserializer jsonDeserializer = new JsonDeserializer();

    private final TargetRuntimeService targetRuntimeService;

    public ProfilerJobEventHandler(ResourcesSubmodelManager resourcesSubmodelManager,
                                   TargetRuntimeService targetRuntimeService) {
        this.resourcesSubmodelManager = resourcesSubmodelManager;
        this.targetRuntimeService = targetRuntimeService;
    }

    @Override
    public Set<String> correlationTypes() {
        return Set.of(ProfilerService.CORRELATION_TYPE);
    }

    @Override
    public void handle(AnsibleJobEventMessage event) {
        var status = event.getStatus();
        if (status == null || !status.isFinal()) {
            return;
        }
        var ids = parseCorrelationId(event.getCorrelation().id());
        if (ids == null) {
            LOG.debug("Ignoring event of ansible job [id='{}'] without profiler/resource correlation", event.getJobId());
            return;
        }
        var profilerId = ids[0];
        var resourceId = ids[1];
        if (status != AnsibleJobStatus.SUCCESSFUL) {
            LOG.warn("Profiler [id='{}'] job [id='{}'] on resource [id='{}'] finished with status {}{}", profilerId,
                    event.getJobId(), resourceId, status,
                    event.getErrorCode() == null ? "" : " (" + event.getErrorCode() + ")");
            return;
        }

        var artifactData = event.getArtifactData();
        var submodelsPerResource = artifactData == null ? null : artifactData.get(ARTIFACT_SUBMODELS);
        if (submodelsPerResource == null) {
            LOG.warn("Profiler [id='{}'] job [id='{}'] on resource [id='{}'] returned no '{}' (or its artifactData was "
                    + "dropped because it was too large)", profilerId, event.getJobId(), resourceId, ARTIFACT_SUBMODELS);
            return;
        }
        if (!(submodelsPerResource instanceof Map<?, ?> map)) {
            LOG.warn("Profiler [id='{}'] job [id='{}']: invalid '{}', expected an object with resource ids as keys",
                    profilerId, event.getJobId(), ARTIFACT_SUBMODELS);
            return;
        }

        var stored = 0;
        for (var entry : map.entrySet()) {
            if (!resourceId.toString().equals(entry.getKey())) {
                LOG.warn("Profiler [id='{}'] job [id='{}']: ignoring submodels of resource '{}', the job ran on resource "
                        + "[id='{}']", profilerId, event.getJobId(), entry.getKey(), resourceId);
                continue;
            }
            if (!(entry.getValue() instanceof List<?> submodels)) {
                LOG.warn("Profiler [id='{}'] job [id='{}']: invalid '{}' of resource [id='{}'], expected a list of "
                        + "submodels", profilerId, event.getJobId(), ARTIFACT_SUBMODELS, resourceId);
                continue;
            }
            for (var element : submodels) {
                if (store(profilerId, event.getJobId(), resourceId, element)) {
                    stored++;
                }
            }
        }
        LOG.info("Profiler [id='{}'] job [id='{}']: stored {} submodel(s) of resource [id='{}']", profilerId,
                event.getJobId(), stored, resourceId);
    }

    private boolean store(UUID profilerId, UUID jobId, UUID resourceId, Object element) {
        Submodel submodel;
        try {
            submodel = this.jsonDeserializer.read(this.objectMapper.valueToTree(element), Submodel.class);
        } catch (DeserializationException | RuntimeException e) {
            LOG.warn("Profiler [id='{}'] job [id='{}']: ignoring an entry of resource [id='{}'] that is no valid AAS "
                    + "submodel ({})", profilerId, jobId, resourceId, e.getClass().getSimpleName());
            return false;
        }
        if (TargetRuntimeSubmodel.isTargetRuntime(submodel)) {
            return storeTargetRuntime(profilerId, jobId, resourceId, submodel);
        }
        var problem = validate(submodel, resourceId);
        if (problem != null) {
            LOG.warn("Profiler [id='{}'] job [id='{}']: ignoring submodel of resource [id='{}']: {}", profilerId, jobId,
                    resourceId, problem);
            return false;
        }
        try {
            this.resourcesSubmodelManager.createOrReplaceSubmodel(resourceId, submodel);
            return true;
        } catch (RuntimeException e) {
            LOG.error("Profiler [id='{}'] job [id='{}']: storing submodel [id='{}'] of resource [id='{}'] failed ({})",
                    profilerId, jobId, submodel.getId(), resourceId, e.getClass().getSimpleName());
            return false;
        }
    }

    /**
     * A target runtime (recognized by its semantic id) is stored in the database of Resource Management, which serves
     * the submodel {@code TargetRuntime} itself, instead of the submodel repository.
     */
    private boolean storeTargetRuntime(UUID profilerId, UUID jobId, UUID resourceId, Submodel submodel) {
        var expectedId = TargetRuntimeSubmodel.submodelIdOf(resourceId);
        if (!expectedId.equals(submodel.getId())) {
            LOG.warn("Profiler [id='{}'] job [id='{}']: ignoring target runtime of resource [id='{}']: submodel id must "
                    + "be '{}'", profilerId, jobId, resourceId, expectedId);
            return false;
        }
        try {
            return this.targetRuntimeService.store(resourceId, submodel).isPresent();
        } catch (RuntimeException e) {
            LOG.error("Profiler [id='{}'] job [id='{}']: storing the target runtime of resource [id='{}'] failed ({})",
                    profilerId, jobId, resourceId, e.getClass().getSimpleName());
            return false;
        }
    }

    /** Reason why the submodel is not accepted for the resource, {@code null} if it is accepted. */
    static String validate(Submodel submodel, UUID resourceId) {
        if (submodel == null) {
            return "empty entry";
        }
        var idShort = submodel.getIdShort();
        if (idShort == null || idShort.isBlank()) {
            return "submodel without idShort";
        }
        var expectedId = idShort + "-" + resourceId;
        if (!expectedId.equals(submodel.getId())) {
            return "submodel id must be '<idShort>-<resourceId>' ('" + expectedId + "')";
        }
        if (ResourcesSubmodelManager.PLATFORM_SUBMODEL_ID_SHORTS.contains(idShort)) {
            return "submodel '" + idShort + "' is maintained by Resource Management";
        }
        return null;
    }

    /** {@code [profilerId, resourceId]} of a correlation id {@code <profilerId>:<resourceId>}, null if invalid. */
    static UUID[] parseCorrelationId(String correlationId) {
        if (correlationId == null) {
            return null;
        }
        var parts = correlationId.split(":");
        if (parts.length != 2) {
            return null;
        }
        try {
            return new UUID[]{UUID.fromString(parts[0]), UUID.fromString(parts[1])};
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
