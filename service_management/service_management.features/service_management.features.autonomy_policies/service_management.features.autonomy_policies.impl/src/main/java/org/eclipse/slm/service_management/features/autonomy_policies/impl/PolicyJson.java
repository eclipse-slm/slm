package org.eclipse.slm.service_management.features.autonomy_policies.impl;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicySpec;
import org.eclipse.slm.service_management.features.autonomy_policies.api.exceptions.AutonomyPolicyInvalidException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeSet;

/**
 * Canonical JSON of a policy spec (object keys sorted recursively, no whitespace, null values omitted) and its SHA-256
 * content hash. A consumer that holds the policy JSON can recompute the hash the same way.
 */
public final class PolicyJson {

    private static final JsonMapper MAPPER = JsonMapper.builder()
            .changeDefaultPropertyInclusion(incl -> incl
                    .withValueInclusion(JsonInclude.Include.NON_NULL)
                    .withContentInclusion(JsonInclude.Include.NON_NULL))
            .build();

    private static final JsonMapper STRICT = JsonMapper.builder()
            .enable(tools.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();

    private PolicyJson() {
    }

    public static String toCanonicalJson(AutonomyPolicySpec spec) {
        JsonNode tree = MAPPER.valueToTree(spec);
        return MAPPER.writeValueAsString(canonicalize(tree));
    }

    /** Strict reading of a policy sent by a client: unknown fields are rejected, not dropped. */
    public static AutonomyPolicySpec fromJsonStrict(JsonNode json) {
        if (json == null || !json.isObject()) {
            throw new AutonomyPolicyInvalidException("Invalid autonomy policy: a JSON object is expected");
        }
        try {
            return STRICT.treeToValue(json, AutonomyPolicySpec.class);
        } catch (tools.jackson.databind.exc.UnrecognizedPropertyException e) {
            throw new AutonomyPolicyInvalidException("Invalid autonomy policy: unknown field '" + e.getPropertyName()
                    + "' at " + e.getPathReference());
        } catch (tools.jackson.core.JacksonException e) {
            throw new AutonomyPolicyInvalidException("Invalid autonomy policy: " + e.getOriginalMessage());
        }
    }

    public static AutonomyPolicySpec fromJson(String json) {
        return MAPPER.readValue(json, AutonomyPolicySpec.class);
    }

    static String toJson(Map<String, String> values) {
        return MAPPER.writeValueAsString(values);
    }

    static Map<String, String> mapFromJson(String json) {
        return MAPPER.readValue(json, new TypeReference<Map<String, String>>() { });
    }

    public static String sha256(String canonicalJson) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(canonicalJson.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static JsonNode canonicalize(JsonNode node) {
        if (node.isObject()) {
            ObjectNode sorted = JsonNodeFactory.instance.objectNode();
            var names = new TreeSet<String>(node.propertyNames());
            for (var name : names) {
                var child = node.get(name);
                if (child != null && !child.isNull()) {
                    sorted.set(name, canonicalize(child));
                }
            }
            return sorted;
        }
        if (node.isArray()) {
            ArrayNode array = JsonNodeFactory.instance.arrayNode();
            node.forEach(child -> array.add(canonicalize(child)));
            return array;
        }
        return node;
    }
}
