package org.eclipse.slm.service_management.features.service_deployment.api.deploymentdefinitions.dockercompose;

import tools.jackson.core.JsonParser;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.deser.std.StdDeserializer;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.util.Iterator;
import java.util.Map;

public class DockerComposeFileDependsOnDeserializer extends StdDeserializer<DockerComposeFileDependsOn> {

    public DockerComposeFileDependsOnDeserializer() {
        this(DockerComposeFileDependsOn.class);
    }

    public DockerComposeFileDependsOnDeserializer(Class<?> vc) {
        super(vc);
    }

    @Override
    public DockerComposeFileDependsOn deserialize(JsonParser jp, DeserializationContext ctxt)
            {
        JsonNode node = ctxt.readTree(jp);
        var dockerComposeFileDependsOn = new DockerComposeFileDependsOn();

        if (node instanceof ObjectNode) {
            Iterator<Map.Entry<String, JsonNode>> iter = node.properties().iterator();
            while (iter.hasNext()) {
                Map.Entry<String, JsonNode> entry = iter.next();
                var serviceName = entry.getKey();
                var conditionValue = entry.getValue().get("condition").stringValue();
                var condition = DockerComposeFileDependsOnConditionType.valueOf(conditionValue.toUpperCase());
                dockerComposeFileDependsOn.put(serviceName, new DockerComposeFileDependsOnDefinition(serviceName, condition));
            }
        }
        else if (node instanceof ArrayNode){
            for (JsonNode arrayNode : node) {
                var serviceName = arrayNode.asString();
                dockerComposeFileDependsOn.put(serviceName, new DockerComposeFileDependsOnDefinition(serviceName));
            }
        }

        return dockerComposeFileDependsOn;
    }
}

