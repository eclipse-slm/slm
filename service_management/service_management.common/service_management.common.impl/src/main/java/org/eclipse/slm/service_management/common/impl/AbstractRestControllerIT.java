package org.eclipse.slm.service_management.common.impl;

import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;

public abstract class AbstractRestControllerIT {

    @Autowired
    protected ObjectMapper objectMapper;

    protected static String asJsonString(final Object obj) {
        try {
            return JsonMapper.builder().build().writeValueAsString(obj);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

}
