package org.eclipse.slm.resource_management.common.resources;

import tools.jackson.databind.json.JsonMapper;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.module.kotlin.KotlinFeature;
import tools.jackson.module.kotlin.KotlinModule;
import org.eclipse.slm.resource_management.common.test_utils.AuthorizationHeaderRequestFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Component
public class ResourcesRestControllerITHelper {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AuthorizationHeaderRequestFactory authorizationHeaderRequestFactory;

    public ResourceDTO getResource(UUID resourceId) throws Exception {
        var path = ResourcesRestApiConfig.BASE_PATH + "/" + resourceId;

        var responseContent = mockMvc.perform(
                        get(path)
                                .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        var objectMapper = JsonMapper.builder()
                .addModule(new KotlinModule.Builder().disable(KotlinFeature.StrictNullChecks).build())
                .build();
        var resource = objectMapper.readValue(responseContent, new TypeReference<ResourceDTO>(){});

        return resource;
    }

    public List<ResourceDTO> getResources() throws Exception {
        var path = ResourcesRestApiConfig.BASE_PATH;

        var responseContent = mockMvc.perform(
                        get(path)
                                .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        var objectMapper = JsonMapper.builder()
                .addModule(new KotlinModule.Builder().disable(KotlinFeature.StrictNullChecks).build())
                .build();
        var resources = objectMapper.readValue(responseContent, new TypeReference<List<ResourceDTO>>(){});

        return resources;
    }

    public static BasicResource getTestResource() {
        var resource = new BasicResource(
                UUID.randomUUID()
        );
        resource.setHostname("testHost-" + UUID.randomUUID());
        resource.setIp("1.2.3.4");
        resource.setAssetId("testAsset-" + UUID.randomUUID());
        resource.setDriverId("testDriver-" + UUID.randomUUID());
        resource.setClusterMember(false);
        resource.setLocationId(UUID.randomUUID());
        resource.setRemoteAccessIds(List.of());
        resource.setCapabilityServiceIds(List.of());
        resource.setFirmwareVersion("firmware-" + UUID.randomUUID());

        return resource;
    }

}
