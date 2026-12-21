package org.eclipse.slm.resource_management.features.profiler.jobs;

import org.eclipse.slm.resource_management.common.target_runtime.TargetRuntimeService;
import org.eclipse.slm.resource_management.common.target_runtime.TargetRuntimeSubmodel;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import org.eclipse.digitaltwin.aas4j.v3.model.Property;
import org.eclipse.digitaltwin.aas4j.v3.model.Submodel;
import org.eclipse.digitaltwin.aas4j.v3.model.SubmodelElementCollection;
import org.eclipse.slm.ansible_service.api.messaging.AnsibleJobEventMessage;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus;
import org.eclipse.slm.ansible_service.api.model.JobCorrelation;
import org.eclipse.slm.resource_management.common.aas.ResourcesSubmodelManager;
import org.eclipse.slm.resource_management.features.profiler.ProfilerService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class ProfilerJobEventHandlerTest {

    private static final UUID PROFILER_ID = UUID.fromString("24729ce0-a405-4b54-ab42-0b71011ad900");
    private static final UUID RESOURCE_ID = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    private static final UUID OTHER_RESOURCE_ID = UUID.fromString("00000000-0000-0000-0000-00000000000b");

    private final ObjectMapper objectMapper = new ObjectMapper();
    private ResourcesSubmodelManager submodelManager;
    private ProfilerJobEventHandler handler;
    private TargetRuntimeService targetRuntimeService;

    @BeforeEach
    void setUp() {
        submodelManager = mock(ResourcesSubmodelManager.class);
        targetRuntimeService = mock(TargetRuntimeService.class);
        handler = new ProfilerJobEventHandler(submodelManager, targetRuntimeService);
    }

    /** A submodel in the AAS V3 JSON format, as returned by the profiler playbooks. */
    private Map<String, Object> submodel(String idShort, UUID resourceId) throws Exception {
        var json = """
                {
                  "modelType": "Submodel",
                  "id": "%s-%s",
                  "idShort": "%s",
                  "kind": "Instance",
                  "semanticId": {"type": "ExternalReference", "keys": [{"type": "GlobalReference", "value": "https://fab-os.org/webcams"}]},
                  "submodelElements": [
                    {
                      "modelType": "SubmodelElementCollection",
                      "idShort": "webcam_video0",
                      "value": [
                        {"modelType": "Property", "idShort": "path", "valueType": "xs:string", "value": "/dev/video0"}
                      ]
                    },
                    {"modelType": "Property", "idShort": "processor_cores", "valueType": "xs:integer", "value": "4"},
                    {"modelType": "Property", "idShort": "is_chroot", "valueType": "xs:boolean", "value": "false"},
                    {
                      "modelType": "SubmodelElementList",
                      "idShort": "all_ipv4_addresses",
                      "typeValueListElement": "Property",
                      "valueTypeListElement": "xs:string",
                      "value": [{"modelType": "Property", "valueType": "xs:string", "value": "10.0.0.1"}]
                    }
                  ]
                }
                """.formatted(idShort, resourceId, idShort);
        return objectMapper.readValue(json, new TypeReference<>() {});
    }

    private static AnsibleJobEventMessage event(AnsibleJobStatus status, String correlationId,
                                                Map<String, Object> artifactData) {
        return new AnsibleJobEventMessage(UUID.randomUUID(), status,
                new JobCorrelation(ProfilerService.CORRELATION_TYPE, correlationId), null, null, artifactData);
    }

    private static String correlationId() {
        return PROFILER_ID + ":" + RESOURCE_ID;
    }

    @Test
    void handlesProfilerCorrelationType() {
        assertThat(handler.correlationTypes()).containsExactly("PROFILER_RUN");
        assertThat(ProfilerService.correlation(PROFILER_ID, RESOURCE_ID).id()).isEqualTo(correlationId());
    }

    @Test
    void successfulJobStoresTheSubmodelsOfItsResource() throws Exception {
        var data = Map.<String, Object>of(ProfilerJobEventHandler.ARTIFACT_SUBMODELS,
                Map.of(RESOURCE_ID.toString(), List.of(submodel("Webcams", RESOURCE_ID), submodel("AnsibleFacts", RESOURCE_ID))));

        handler.handle(event(AnsibleJobStatus.SUCCESSFUL, correlationId(), data));

        var captor = ArgumentCaptor.forClass(Submodel.class);
        verify(submodelManager, times(2)).createOrReplaceSubmodel(eq(RESOURCE_ID), captor.capture());
        var webcams = captor.getAllValues().get(0);
        assertThat(webcams.getId()).isEqualTo("Webcams-" + RESOURCE_ID);
        assertThat(webcams.getIdShort()).isEqualTo("Webcams");
        var collection = (SubmodelElementCollection) webcams.getSubmodelElements().get(0);
        assertThat(((Property) collection.getValue().get(0)).getValue()).isEqualTo("/dev/video0");
        assertThat(captor.getAllValues().get(1).getId()).isEqualTo("AnsibleFacts-" + RESOURCE_ID);
    }

    /** The result of the target runtime probe (probe.yml of slm-pr-ansible-facts, convert_to_sm). */
    private Map<String, Object> targetRuntime(UUID resourceId) throws Exception {
        var json = """
                {
                  "modelType": "Submodel",
                  "id": "TargetRuntime-%s",
                  "idShort": "TargetRuntime",
                  "semanticId": {"type": "ExternalReference", "keys": [{"type": "GlobalReference", "value": "https://eclipse-slm.github.io/semantics/target-runtime/1"}]},
                  "submodelElements": [
                    {
                      "modelType": "SubmodelElementList",
                      "idShort": "python_interpreters",
                      "typeValueListElement": "SubmodelElementCollection",
                      "value": [
                        {"modelType": "SubmodelElementCollection", "value": [
                          {"modelType": "Property", "idShort": "path", "valueType": "xs:string", "value": "/usr/bin/python3"},
                          {"modelType": "Property", "idShort": "version", "valueType": "xs:string", "value": "3.6.9"}
                        ]}
                      ]
                    },
                    {"modelType": "Property", "idShort": "os_id", "valueType": "xs:string", "value": "ubuntu"},
                    {"modelType": "Property", "idShort": "init_system", "valueType": "xs:string", "value": "systemd"}
                  ]
                }
                """.formatted(resourceId);
        return objectMapper.readValue(json, new TypeReference<>() {});
    }

    @Test
    void targetRuntimeGoesToTheDatabaseNotToTheSubmodelRepository() throws Exception {
        var data = Map.<String, Object>of(ProfilerJobEventHandler.ARTIFACT_SUBMODELS,
                Map.of(RESOURCE_ID.toString(), List.of(targetRuntime(RESOURCE_ID))));

        handler.handle(event(AnsibleJobStatus.SUCCESSFUL, correlationId(), data));

        var captor = ArgumentCaptor.forClass(Submodel.class);
        verify(targetRuntimeService).store(eq(RESOURCE_ID), captor.capture());
        var runtime = TargetRuntimeSubmodel.parse(RESOURCE_ID, captor.getValue(), null);
        assertThat(runtime.pythonVersions()).containsExactly("3.6.9");
        assertThat(runtime.osId()).isEqualTo("ubuntu");
        verifyNoInteractions(submodelManager);
    }

    @Test
    void targetRuntimeWithForeignIdIsIgnored() throws Exception {
        var data = Map.<String, Object>of(ProfilerJobEventHandler.ARTIFACT_SUBMODELS,
                Map.of(RESOURCE_ID.toString(), List.of(targetRuntime(OTHER_RESOURCE_ID))));

        handler.handle(event(AnsibleJobStatus.SUCCESSFUL, correlationId(), data));

        verifyNoInteractions(targetRuntimeService, submodelManager);
    }

    @Test
    void submodelsOfOtherResourcesAreIgnored() throws Exception {
        var data = Map.<String, Object>of(ProfilerJobEventHandler.ARTIFACT_SUBMODELS,
                Map.of(OTHER_RESOURCE_ID.toString(), List.of(submodel("Webcams", OTHER_RESOURCE_ID))));

        handler.handle(event(AnsibleJobStatus.SUCCESSFUL, correlationId(), data));

        verifyNoInteractions(submodelManager);
    }

    @Test
    void submodelsWithForeignIdOrPlatformIdShortOrInvalidContentAreIgnored() throws Exception {
        var foreignId = submodel("Webcams", OTHER_RESOURCE_ID);
        var platform = submodel("Nameplate", RESOURCE_ID);
        var valid = submodel("Webcams", RESOURCE_ID);
        var data = Map.<String, Object>of(ProfilerJobEventHandler.ARTIFACT_SUBMODELS,
                Map.of(RESOURCE_ID.toString(), List.of(foreignId, platform, "not a submodel", Map.of("modelType", 5), valid)));

        handler.handle(event(AnsibleJobStatus.SUCCESSFUL, correlationId(), data));

        var captor = ArgumentCaptor.forClass(Submodel.class);
        verify(submodelManager, times(1)).createOrReplaceSubmodel(eq(RESOURCE_ID), captor.capture());
        assertThat(captor.getValue().getId()).isEqualTo("Webcams-" + RESOURCE_ID);
    }

    @Test
    void failureWhileStoringOneSubmodelDoesNotStopTheOthers() throws Exception {
        var first = submodel("Webcams", RESOURCE_ID);
        var second = submodel("AnsibleFacts", RESOURCE_ID);
        doThrow(new IllegalStateException("AAS missing")).doNothing()
                .when(submodelManager).createOrReplaceSubmodel(eq(RESOURCE_ID), any());

        handler.handle(event(AnsibleJobStatus.SUCCESSFUL, correlationId(),
                Map.of(ProfilerJobEventHandler.ARTIFACT_SUBMODELS, Map.of(RESOURCE_ID.toString(), List.of(first, second)))));

        verify(submodelManager, times(2)).createOrReplaceSubmodel(eq(RESOURCE_ID), any());
    }

    @ParameterizedTest
    @EnumSource(value = AnsibleJobStatus.class, names = {"SUCCESSFUL"}, mode = EnumSource.Mode.EXCLUDE)
    void nonSuccessfulOrNonFinalStatusesStoreNothing(AnsibleJobStatus status) throws Exception {
        var data = Map.<String, Object>of(ProfilerJobEventHandler.ARTIFACT_SUBMODELS,
                Map.of(RESOURCE_ID.toString(), List.of(submodel("Webcams", RESOURCE_ID))));

        handler.handle(event(status, correlationId(), data));

        verifyNoInteractions(submodelManager);
    }

    @Test
    void missingOrInvalidArtifactDataAndLegacyCorrelationStoreNothing() throws Exception {
        var valid = Map.<String, Object>of(ProfilerJobEventHandler.ARTIFACT_SUBMODELS,
                Map.of(RESOURCE_ID.toString(), List.of(submodel("Webcams", RESOURCE_ID))));

        handler.handle(event(AnsibleJobStatus.SUCCESSFUL, correlationId(), null));
        handler.handle(event(AnsibleJobStatus.SUCCESSFUL, correlationId(), Map.of("other", "x")));
        handler.handle(event(AnsibleJobStatus.SUCCESSFUL, correlationId(),
                Map.of(ProfilerJobEventHandler.ARTIFACT_SUBMODELS, List.of())));
        handler.handle(event(AnsibleJobStatus.SUCCESSFUL, correlationId(),
                Map.of(ProfilerJobEventHandler.ARTIFACT_SUBMODELS, Map.of(RESOURCE_ID.toString(), "x"))));
        handler.handle(event(AnsibleJobStatus.SUCCESSFUL, PROFILER_ID.toString(), valid));
        handler.handle(event(AnsibleJobStatus.SUCCESSFUL, "a:b", valid));
        handler.handle(event(null, correlationId(), valid));

        verifyNoInteractions(submodelManager);
    }
}
