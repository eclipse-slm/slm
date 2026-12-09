package org.eclipse.slm.resource_management.features.capabilities.model;

import org.eclipse.slm.resource_management.features.capabilities.dto.CapabilityDTOApi;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.io.InputStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The member types of a cluster capability must survive the way into and out of the API: capability.json (git
 * import and {@code POST /resources/capabilities}) -> DTO -> model, and model -> DTO -> JSON. Without them the
 * capability is no cluster type ({@link Capability#isCluster()}) and clusters can neither be created nor scaled.
 */
class CapabilityClusterMemberTypesTest {

    private final JsonMapper jsonMapper = JsonMapper.builder().findAndAddModules().build();

    private CapabilityDTOApi readClusterCapability() throws Exception {
        try (InputStream in = getClass().getResourceAsStream("/gitimport/cluster-capability.json")) {
            return jsonMapper.readValue(in, CapabilityDTOApi.class);
        }
    }

    @Test
    void memberTypesAreReadFromCapabilityJson() throws Exception {
        var dto = readClusterCapability();

        assertThat(dto.getClusterMemberTypes()).containsExactly(
                new ClusterMemberType("Server", "k3s_server", 1, true),
                new ClusterMemberType("Agent", "k3s_agent", 0, true));
    }

    @Test
    void memberTypesAreMappedToTheModelAndBack() throws Exception {
        var dto = readClusterCapability();

        var model = CapabilityMapper.INSTANCE.toModel(dto);
        assertThat(model.isCluster()).isTrue();
        assertThat(model.getClusterMemberTypes()).isEqualTo(dto.getClusterMemberTypes());

        var dtoAgain = CapabilityMapper.INSTANCE.toDto(model);
        assertThat(dtoAgain.getClusterMemberTypes()).isEqualTo(dto.getClusterMemberTypes());

        var json = jsonMapper.readTree(jsonMapper.writeValueAsString(dtoAgain));
        assertThat(json.get("clusterMemberTypes")).hasSize(2);
        assertThat(json.get("clusterMemberTypes").get(0).get("prettyName").asString()).isEqualTo("k3s_server");
    }

    @Test
    void capabilityWithoutMemberTypesIsNoCluster() throws Exception {
        try (InputStream in = getClass().getResourceAsStream("/gitimport/capability.json")) {
            var model = CapabilityMapper.INSTANCE.toModel(jsonMapper.readValue(in, CapabilityDTOApi.class));
            assertThat(model.isCluster()).isFalse();
        }
    }
}
