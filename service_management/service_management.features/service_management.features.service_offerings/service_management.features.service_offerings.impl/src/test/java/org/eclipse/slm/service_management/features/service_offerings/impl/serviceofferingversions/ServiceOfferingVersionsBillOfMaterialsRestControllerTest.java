package org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions;

import com.c4_soft.springaddons.security.oauth2.test.annotations.WithMockJwtAuth;
import org.eclipse.slm.service_management.common.impl.AbstractRestControllerIT;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.BillOfMaterialsNotFoundException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.BillOfMaterialsTooLargeException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.InvalidBillOfMaterialsException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersion;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferings.ServiceOfferingWriteGuard;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(ServiceOfferingVersionsRestController.class)
@ContextConfiguration(classes = {ServiceOfferingVersionsRestController.class})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@WithMockJwtAuth
@DisplayName("REST API | Bill of materials of service offering versions")
class ServiceOfferingVersionsBillOfMaterialsRestControllerTest extends AbstractRestControllerIT {

    private static final String BOM = "{\"bomFormat\":\"CycloneDX\",\"specVersion\":\"1.6\",\"components\":[]}";

    private final UUID offeringId = UUID.randomUUID();

    private final UUID versionId = UUID.randomUUID();

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ServiceOfferingVersionHandler serviceOfferingVersionHandler;

    @MockitoBean
    private ServiceOfferingWriteGuard writeGuard;

    private String path() {
        return "/services/offerings/" + offeringId + "/versions/" + versionId + "/bill-of-materials";
    }

    @Test
    void getReturnsTheStoredDocumentUnchanged() throws Exception {
        when(serviceOfferingVersionHandler.getBillOfMaterials(offeringId, versionId)).thenReturn(BOM);

        mockMvc.perform(get(path()).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(content().string(BOM));
    }

    @Test
    void getWithoutBomIsNotFound() throws Exception {
        when(serviceOfferingVersionHandler.getBillOfMaterials(offeringId, versionId))
                .thenThrow(new BillOfMaterialsNotFoundException(versionId));

        mockMvc.perform(get(path()).with(csrf())).andExpect(status().isNotFound());
    }

    @Test
    void putStoresTheRawDocument() throws Exception {
        mockMvc.perform(put(path()).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(BOM))
                .andExpect(status().isOk());
        mockMvc.perform(put(path()).with(csrf()).contentType("application/vnd.cyclonedx+json").content(BOM))
                .andExpect(status().isOk());

        verify(serviceOfferingVersionHandler, org.mockito.Mockito.times(2)).setBillOfMaterials(offeringId, versionId, BOM);
    }

    @Test
    void putOfInvalidDocumentIsBadRequest() throws Exception {
        doThrow(new InvalidBillOfMaterialsException("no CycloneDX"))
                .when(serviceOfferingVersionHandler).setBillOfMaterials(eq(offeringId), eq(versionId), any());

        mockMvc.perform(put(path()).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"bomFormat\":\"SPDX\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void putOfTooLargeDocumentIsPayloadTooLarge() throws Exception {
        doThrow(new BillOfMaterialsTooLargeException(6_000_000, 5_242_880))
                .when(serviceOfferingVersionHandler).setBillOfMaterials(eq(offeringId), eq(versionId), any());

        mockMvc.perform(put(path()).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(BOM))
                .andExpect(status().isPayloadTooLarge());
    }

    @Test
    void versionsTellWhetherTheyHaveABom() throws Exception {
        var withBom = new ServiceOfferingVersion(versionId, null, "1.0.0", null);
        var withoutBom = new ServiceOfferingVersion(UUID.randomUUID(), null, "2.0.0", null);
        when(serviceOfferingVersionHandler.getServiceOfferingVersionsOfServiceOffering(offeringId))
                .thenReturn(List.of(withBom, withoutBom));
        when(serviceOfferingVersionHandler.getVersionIdsWithBillOfMaterials(any())).thenReturn(Set.of(versionId));

        mockMvc.perform(get("/services/offerings/" + offeringId + "/versions").with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].hasBillOfMaterials").value(true))
                .andExpect(jsonPath("$[1].hasBillOfMaterials").value(false));
    }

    @Test
    void deleteRemovesTheDocument() throws Exception {
        mockMvc.perform(delete(path()).with(csrf())).andExpect(status().isOk());

        verify(serviceOfferingVersionHandler).deleteBillOfMaterials(offeringId, versionId);
    }
}
