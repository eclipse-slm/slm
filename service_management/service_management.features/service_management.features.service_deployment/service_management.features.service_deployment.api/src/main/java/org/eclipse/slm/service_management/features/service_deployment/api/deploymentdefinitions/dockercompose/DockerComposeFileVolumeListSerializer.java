package org.eclipse.slm.service_management.features.service_deployment.api.deploymentdefinitions.dockercompose;

import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.ValueSerializer;
import tools.jackson.databind.SerializationContext;

import java.util.List;

public class DockerComposeFileVolumeListSerializer extends ValueSerializer<List<DockerComposeFileVolume>> {

    @Override
    public void serialize(List<DockerComposeFileVolume> value, JsonGenerator jgen,
                          SerializationContext provider) {
        jgen.writeStartArray();
        for (var volume : value)
        {
            jgen.writeString(volume.toVolumeString());
        }
        jgen.writeEndArray();
    }

}

