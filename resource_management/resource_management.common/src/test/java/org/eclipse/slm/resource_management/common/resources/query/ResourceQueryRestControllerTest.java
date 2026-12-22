package org.eclipse.slm.resource_management.common.resources.query;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest
@ContextConfiguration(classes = ResourceQueryRestController.class)
@ActiveProfiles("test")
class ResourceQueryRestControllerTest {

    @Autowired MockMvc mockMvc;
    @MockitoBean ResourceQueryService service;

    @Test
    void queryHasDefaultsAndReturnsThePage() throws Exception {
        var item = new ResourceQueryItem(UUID.randomUUID());
        item.setHostname("plc-1");
        item.setProduct("PLC X");
        when(service.query(eq(ResourceFilter.ALL), eq("hostname"), eq(SortDirection.asc), eq(0), eq(50), any()))
                .thenReturn(new ResourcePage(List.of(item), 1, 0, 50));

        mockMvc.perform(get("/resources/query").with(jwt()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].id").value(item.getId().toString()))
                .andExpect(jsonPath("$.items[0].hostname").value("plc-1"))
                .andExpect(jsonPath("$.items[0].product").value("PLC X"))
                .andExpect(jsonPath("$.items[0].availableFirmwareVersion").isEmpty());
    }

    @Test
    void parametersArePassedOn() throws Exception {
        var location = UUID.randomUUID();
        var capability = UUID.randomUUID();
        mockMvc.perform(get("/resources/query").with(jwt()).param("q", "a").param("locationId", location.toString())
                        .param("product", "p").param("manufacturer", "m").param("capabilityId", capability.toString())
                        .param("state", "NO_LOCATION").param("sort", "ip").param("direction", "desc")
                        .param("page", "2").param("size", "10"))
                .andExpect(status().isOk());

        verify(service).query(eq(new ResourceFilter("a", location, "p", "m", capability, ResourceState.NO_LOCATION)),
                eq("ip"), eq(SortDirection.desc), eq(2), eq(10), any());
    }

    @Test
    void unknownValuesAreRejected() throws Exception {
        mockMvc.perform(get("/resources/query").with(jwt()).param("direction", "up")).andExpect(status().isBadRequest());
        for (var filter : List.of("grade", "grade:A,grade:B")) {
            mockMvc.perform(get("/resources/query/facets").with(jwt()).param("filter", filter)).andExpect(status().isBadRequest());
        }
        mockMvc.perform(get("/resources/query/ids").with(jwt()).param("state", "BROKEN")).andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }

    @Test
    void filtersOfExtensionsArePassedOn() throws Exception {
        var filter = new ResourceFilter(null, null, null, null, null, null, Map.of("grade", "A", "color", "RED"));
        mockMvc.perform(get("/resources/query").with(jwt()).param("filter", "grade:A,color:RED").param("sort", "stars"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/resources/query/ids").with(jwt()).param("filter", "grade:A", "color:RED")).andExpect(status().isOk());
        mockMvc.perform(put("/resources/bulk/location").with(jwt()).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"filter\": {\"extensions\": {\"grade\": \"A\", \"color\": \"RED\"}}}"))
                .andExpect(status().isOk());

        verify(service).query(eq(filter), eq("stars"), eq(SortDirection.asc), eq(0), eq(50), any());
        verify(service).ids(eq(filter), any());
        verify(service).setLocation(eq(new BulkLocationRequest(null, filter, null)), any());
    }

    @Test
    void bulkAcceptsAFilterWithOnlySomeConditions() throws Exception {
        var skipped = UUID.randomUUID();
        when(service.setLocation(eq(new BulkLocationRequest(null,
                new ResourceFilter(null, null, "PLC X", null, null, null), null)), any()))
                .thenReturn(new BulkResult(3, List.of(new BulkResult.Skipped(skipped, BulkResult.BulkSkipReason.NOT_FOUND))));

        mockMvc.perform(put("/resources/bulk/location").with(jwt()).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"filter\": {\"product\": \"PLC X\"}, \"locationId\": null}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changed").value(3))
                .andExpect(jsonPath("$.skipped[0].reason").value("NOT_FOUND"));
    }

    @Test
    void lookupReadsTheIdsOfTheBody() throws Exception {
        var id = UUID.randomUUID();
        when(service.lookup(eq(List.of(id)), any())).thenReturn(List.of(new ResourceLookupItem(id, "plc-1", "10.0.0.1")));

        mockMvc.perform(post("/resources/lookup").with(jwt()).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ids\": [\"" + id + "\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].ip").value("10.0.0.1"));
    }
}
