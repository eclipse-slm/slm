package org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.DeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.docker.container.DockerContainerDeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.MaskedSecretWithoutValueException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.filearchive.FileArchiveDeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOption;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionCategory;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionType;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionValueType;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Secret values in a service offering version: default values of options of type PASSWORD, the environment variables of
 * a Docker container these options belong to, and fixed {@code secretVariables} of a file archive. References to
 * service options ({@code ${option key}}) are not secret.
 *
 * <p>Masking always works on copies, the version itself (a JPA entity) is never changed. In the text of compose files,
 * env files and manifests only the values that are known to be secret are masked: a password written into such a file
 * without a PASSWORD option is not recognised.
 */
public final class OfferingSecrets {

    public static final String MASK = "******";

    /** Instead of {@link #MASK} in a comparison of two versions, for a value that differs between them. */
    static final String MASK_CHANGED = MASK + " (changed)";

    private static final Pattern OPTION_REFERENCE = Pattern.compile("\\$\\{[^}]+}");

    /** Fields of a deployment definition with text that can repeat a secret value. */
    private static final List<String> TEXT_FIELDS = List.of("composeFile", "dotEnvFile", "envFiles", "manifestFile",
            "environmentVariables", "labels", "variables");

    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();

    private OfferingSecrets() {
    }

    /** Replaces the deployment definition and the service options of the response by copies with masked values. */
    public static void mask(ServiceOfferingVersionDTOApi version) {
        JsonNode definition = MAPPER.valueToTree(version.getDeploymentDefinition());
        JsonNode categories = MAPPER.valueToTree(version.getServiceOptionCategories());
        mask(definition, categories, null, null);
        try {
            version.setDeploymentDefinition(MAPPER.treeToValue(definition, DeploymentDefinition.class));
            version.setServiceOptionCategories(MAPPER.convertValue(categories, new TypeReference<List<ServiceOptionCategory>>() { }));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Service offering version cannot be masked", e);
        }
    }

    /**
     * Masks the secret values of a version given as JSON. With the JSON of a base version (else null), values that
     * differ from the base are masked with {@link #MASK_CHANGED}, so that a comparison still shows the change.
     */
    static void mask(JsonNode definition, JsonNode categories, JsonNode baseDefinition, JsonNode baseCategories) {
        var secrets = secretsOf(definition, categories);
        var baseSecrets = secretsOf(baseDefinition, baseCategories);
        var secretTexts = textsOf(secrets.values());
        secrets.forEach((id, secret) -> {
            var base = baseSecrets.get(id);
            var changed = base != null && !base.value().equals(secret.value());
            secret.holder().put(secret.field(), changed ? MASK_CHANGED : MASK);
        });
        if (definition instanceof ObjectNode definitionObject && !secretTexts.isEmpty()) {
            for (var field : TEXT_FIELDS) {
                if (definitionObject.has(field)) {
                    definitionObject.set(field, maskTexts(definitionObject.get(field), secretTexts));
                }
            }
        }
    }

    /**
     * Puts the stored values in place of masks a client sent back unchanged.
     *
     * @param stored the stored version, null for a new one
     * @throws MaskedSecretWithoutValueException if there is no stored value for a mask
     */
    public static void restore(ServiceOfferingVersion update, ServiceOfferingVersion stored) {
        var storedOptions = stored == null ? Map.<String, ServiceOption>of() : passwordOptions(stored);
        var updatedOptions = passwordOptions(update);
        for (var option : options(update).toList()) {
            var storedOption = storedOptions.get(option.getId());
            if (!MASK.equals(option.getDefaultValue()) || !(isPassword(option) || storedOption != null)) {
                continue;
            }
            // Not into an option of another type: its value would no longer be masked
            if (!isPassword(option) || storedOption == null || storedOption.getDefaultValue() == null) {
                throw new MaskedSecretWithoutValueException(option.getKey());
            }
            option.setDefaultValue(storedOption.getDefaultValue());
        }
        if (update.getDeploymentDefinition() instanceof DockerContainerDeploymentDefinition container) {
            var storedVariables = new LinkedHashMap<String, Object>();
            if (stored != null && stored.getDeploymentDefinition() instanceof DockerContainerDeploymentDefinition saved) {
                saved.getEnvironmentVariables().forEach(v -> storedVariables.put(v.getKey(), v.getValue()));
            }
            for (var variable : container.getEnvironmentVariables()) {
                if (MASK.equals(variable.getValue())
                        && (isEnvironmentVariable(updatedOptions.get(variable.getKey()))
                        || isEnvironmentVariable(storedOptions.get(variable.getKey())))) {
                    variable.setValue(storedValue(variable.getKey(), storedVariables));
                }
            }
        }
        if (update.getDeploymentDefinition() instanceof FileArchiveDeploymentDefinition archive
                && archive.getSecretVariables().containsValue(MASK)) {
            var storedVariables = stored != null
                    && stored.getDeploymentDefinition() instanceof FileArchiveDeploymentDefinition saved
                    ? saved.getSecretVariables() : Map.<String, String>of();
            var variables = new LinkedHashMap<>(archive.getSecretVariables());
            variables.replaceAll((name, value) -> MASK.equals(value) ? storedValue(name, storedVariables) : value);
            archive.setSecretVariables(variables);
        }
    }

    /** Default value of the option if it is of type PASSWORD and has one: what a mask sent for the option stands for. */
    public static Optional<Object> defaultOf(ServiceOfferingVersion version, String serviceOptionId) {
        return Optional.ofNullable(passwordOptions(version).get(serviceOptionId)).map(ServiceOption::getDefaultValue);
    }

    /** Whether the value of an order is the mask of an option of type PASSWORD. */
    public static boolean isMasked(ServiceOfferingVersion version, String serviceOptionId, Object value) {
        return MASK.equals(value) && passwordOptions(version).containsKey(serviceOptionId);
    }

    public static boolean isPassword(ServiceOption option) {
        return option.getValueType() == ServiceOptionValueType.PASSWORD;
    }

    private static <T> T storedValue(String name, Map<String, T> stored) {
        var value = stored.get(name);
        if (value == null) {
            throw new MaskedSecretWithoutValueException(name);
        }
        return value;
    }

    private static Stream<ServiceOption> options(ServiceOfferingVersion version) {
        return version.getServiceOptionCategories().stream().flatMap(category -> category.getServiceOptions().stream());
    }

    private static Map<String, ServiceOption> passwordOptions(ServiceOfferingVersion version) {
        return options(version).filter(OfferingSecrets::isPassword)
                .collect(Collectors.toMap(ServiceOption::getId, option -> option, (first, second) -> first));
    }

    private static boolean isEnvironmentVariable(ServiceOption option) {
        return option != null && option.getOptionType() == ServiceOptionType.ENVIRONMENT_VARIABLE;
    }

    private record Secret(ObjectNode holder, String field, String value) { }

    /** Secret values by a key that identifies the same value in another version. */
    private static Map<String, Secret> secretsOf(JsonNode definition, JsonNode categories) {
        var secrets = new LinkedHashMap<String, Secret>();
        var secretVariables = new HashSet<String>();
        if (categories != null) {
            for (var category : categories) {
                for (var option : category.path("serviceOptions")) {
                    if (!ServiceOptionValueType.PASSWORD.name().equals(option.path("valueType").asText())) {
                        continue;
                    }
                    var relation = option.path("relation").asText();
                    var key = option.path("key").asText();
                    add(secrets, "option " + relation + "|" + key, option, "defaultValue");
                    if (relation.isEmpty()
                            && ServiceOptionType.ENVIRONMENT_VARIABLE.name().equals(option.path("optionType").asText())) {
                        secretVariables.add(key);
                    }
                }
            }
        }
        if (definition != null) {
            for (var variable : definition.path("environmentVariables")) {
                var key = variable.path("key").asText();
                if (secretVariables.contains(key)) {
                    add(secrets, "environment " + key, variable, "value");
                }
            }
            var archiveSecrets = definition.path("secretVariables");
            archiveSecrets.fieldNames().forEachRemaining(name ->
                    add(secrets, "secret variable " + name, archiveSecrets, name));
        }
        return secrets;
    }

    private static void add(Map<String, Secret> secrets, String id, JsonNode holder, String field) {
        var value = holder.path(field);
        if (value.isMissingNode() || value.isNull()) {
            return;
        }
        var text = value.asText();
        // Nothing but references (and separators) around them is no secret
        var fixedPart = OPTION_REFERENCE.matcher(text).replaceAll("");
        if (!fixedPart.isBlank()) {
            secrets.put(id, new Secret((ObjectNode) holder, field, text));
        }
    }

    /** The values as they can appear in a text (plain or, as in a Kubernetes Secret, base64), longest first. */
    private static List<Pattern> textsOf(Iterable<Secret> secrets) {
        Set<String> texts = new HashSet<>();
        for (var secret : secrets) {
            texts.add(secret.value());
            texts.add(Base64.getEncoder().encodeToString(secret.value().getBytes(StandardCharsets.UTF_8)));
        }
        return new ArrayList<>(texts).stream()
                .sorted(Comparator.comparingInt(String::length).reversed())
                .map(text -> Pattern.compile("(?<!\\w)" + Pattern.quote(text) + "(?!\\w)"))
                .toList();
    }

    private static JsonNode maskTexts(JsonNode node, List<Pattern> secrets) {
        if (node.isTextual()) {
            var text = node.textValue();
            for (var secret : secrets) {
                text = secret.matcher(text).replaceAll(Matcher.quoteReplacement(MASK));
            }
            return Objects.equals(text, node.textValue()) ? node : MAPPER.getNodeFactory().textNode(text);
        }
        if (node instanceof ObjectNode object) {
            List<String> names = new ArrayList<>();
            object.fieldNames().forEachRemaining(names::add);
            names.stream().filter(name -> !"key".equals(name)).forEach(name -> object.set(name, maskTexts(object.get(name), secrets)));
        } else if (node instanceof com.fasterxml.jackson.databind.node.ArrayNode array) {
            for (int i = 0; i < array.size(); i++) {
                array.set(i, maskTexts(array.get(i), secrets));
            }
        }
        return node;
    }
}
