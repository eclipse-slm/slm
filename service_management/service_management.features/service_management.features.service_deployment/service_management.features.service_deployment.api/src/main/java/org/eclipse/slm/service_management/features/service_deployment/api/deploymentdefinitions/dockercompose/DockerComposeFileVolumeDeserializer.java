package org.eclipse.slm.service_management.features.service_deployment.api.deploymentdefinitions.dockercompose;

import tools.jackson.core.JsonParser;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.deser.std.StdDeserializer;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.module.kotlin.KotlinFeature;
import tools.jackson.module.kotlin.KotlinModule;


public class DockerComposeFileVolumeDeserializer extends StdDeserializer<DockerComposeFileVolume> {

    public DockerComposeFileVolumeDeserializer() {
        this(DockerComposeFileVolume.class);
    }

    public DockerComposeFileVolumeDeserializer(Class<?> vc) {
        super(vc);
    }

    @Override
    public DockerComposeFileVolume deserialize(JsonParser jp, DeserializationContext ctxt)
            {
        JsonNode node = ctxt.readTree(jp);

        if (node instanceof ObjectNode) {
            var mapper = JsonMapper.builder()
                    .addModule(new KotlinModule.Builder().disable(KotlinFeature.StrictNullChecks).build())
                    .build();
            return mapper.treeToValue(node, DockerComposeFileVolume.class);
        }
        else {
            var volumeString = node.stringValue();
            return new DockerComposeFileVolume(volumeString);
        }
    }
}

