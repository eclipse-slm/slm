package org.eclipse.slm.service_management.features.service_deployment.api.deploymentdefinitions.dockercompose;

import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.ValueSerializer;
import tools.jackson.databind.SerializationContext;

import java.util.Map;

public class DockerComposeFileVolumeMapSerializer extends ValueSerializer<Map<String, Object>> {

    @Override
    public void serialize(Map<String, Object> value, JsonGenerator jgen,
                          SerializationContext provider) {
        jgen.writeStartObject();
        for (var volumeDefinition : value.entrySet())
        {
            if (volumeDefinition.getValue() == null)
            {
                jgen.writeObjectPropertyStart(volumeDefinition.getKey());
                jgen.writeStringProperty("driver", "local");
                jgen.writeEndObject();

            }
            else
            {
                jgen.writePOJOProperty(volumeDefinition.getKey(), volumeDefinition.getValue());
            }
        }
        jgen.writeEndObject();
    }

}

