package org.eclipse.slm.service_management.features.service_deployment.api.deploymentdefinitions.dockercompose;

import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.ValueSerializer;
import tools.jackson.databind.SerializationContext;


public class DockerComposeFileDependsOnSerializer extends ValueSerializer<DockerComposeFileDependsOn> {

    @Override
    public void serialize(DockerComposeFileDependsOn value, JsonGenerator jgen,
                          SerializationContext provider) {


        if (value.values().stream().findFirst().get().getCondition() == null) {
            jgen.writeStartArray();
            for (var dependsOnEntry : value.entrySet()) {
                jgen.writeString(dependsOnEntry.getValue().getServiceName());
            }
            jgen.writeEndArray();
        }
        else {
            jgen.writeStartObject();
            for (var dependsOnEntry : value.entrySet()) {
                jgen.writeObjectPropertyStart(dependsOnEntry.getValue().getServiceName());
                jgen.writeStringProperty("condition", dependsOnEntry.getValue().getCondition().getValue());
                jgen.writeEndObject();

            }
            jgen.writeEndObject();
        }
    }

}

