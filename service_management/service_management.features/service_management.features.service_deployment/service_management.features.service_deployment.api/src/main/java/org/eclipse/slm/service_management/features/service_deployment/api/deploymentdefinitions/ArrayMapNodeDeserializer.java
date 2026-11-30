package org.eclipse.slm.service_management.features.service_deployment.api.deploymentdefinitions;

import tools.jackson.databind.json.JsonMapper;
import tools.jackson.core.JsonParser;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.deser.std.StdDeserializer;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.lang.reflect.InvocationTargetException;
import java.util.Map;

public class ArrayMapNodeDeserializer<T extends Map<String, Object>> extends StdDeserializer<T> {

    public ArrayMapNodeDeserializer() {
        this(java.util.Map.class);
    }

    public ArrayMapNodeDeserializer(Class<?> vc) {
        super(vc);
    }

    @Override
    public T deserialize(JsonParser jp, DeserializationContext ctxt)
            {
        JsonNode jsonNode = ctxt.readTree(jp);

        T map = null;
        try {
            map = (T)this._valueClass.getDeclaredConstructor().newInstance();
        } catch (InstantiationException e) {
            throw new RuntimeException(e);
        } catch (IllegalAccessException e) {
            throw new RuntimeException(e);
        } catch (InvocationTargetException e) {
            throw new RuntimeException(e);
        } catch (NoSuchMethodException e) {
            throw new RuntimeException(e);
        }

        if (jsonNode.isArray()) {
            var arrayNode = (ArrayNode) jsonNode;
            for (var element : arrayNode) {
                if (element.stringValue().contains("=")) {
                    try {
                        var envVarKey = element.stringValue().split("=", 2)[0];
                        String envVarValue = "";
                        if (element.stringValue().split("=").length > 1) {
                            envVarValue = element.stringValue().split("=", 2)[1];
                        }
                        map.put(envVarKey, envVarValue);
                    } catch (Exception e) {
                        System.out.println(e.getMessage());
                        int i = 0;
                    }

                }
                else {
                    map.put(element.stringValue(), null);
                }
            }

        } else if (jsonNode.isObject()) {
            var objectNode = (ObjectNode) jsonNode;
            var iter = objectNode.properties().iterator();
            while (iter.hasNext()) {
                Map.Entry<String, JsonNode> entry = iter.next();
                if (entry.getValue() instanceof ObjectNode) {
                    var mapper = JsonMapper.builder().build();
                    var valueAsMap = mapper.convertValue(entry.getValue(), Map.class);
                    map.put(entry.getKey(), valueAsMap);
                }
                else {
                    map.put(entry.getKey(), entry.getValue().asString());
                }
            }
        }

        return map;
    }
}

