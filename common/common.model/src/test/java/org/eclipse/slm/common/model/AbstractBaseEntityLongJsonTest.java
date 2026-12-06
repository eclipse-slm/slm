package org.eclipse.slm.common.model;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Entities with a database generated id are sent to clients as JSON (e.g. the service categories) and are read
 * back by them (Feign). The id has to survive this round trip, otherwise a client that refers to the entity by id
 * (e.g. the service offering initializer) sends id 0.
 */
class AbstractBaseEntityLongJsonTest {

    static class Entity extends AbstractBaseEntityLong {
        public String name;
    }

    // Same set-up as the auto configured mapper of Spring Boot: modules on the classpath are registered
    private final JsonMapper mapper = JsonMapper.builder().findAndAddModules().build();

    @Test
    void idIsReadFromJson() throws Exception {
        var entity = mapper.readValue("{\"id\":3,\"name\":\"Database\"}", Entity.class);

        assertEquals("Database", entity.name);
        assertEquals(3L, entity.getId());
    }

    @Test
    void idSurvivesRoundTrip() throws Exception {
        var json = mapper.writeValueAsString(mapper.readValue("{\"id\":7,\"name\":\"IDE\"}", Entity.class));

        assertEquals(7L, mapper.readValue(json, Entity.class).getId());
    }
}
