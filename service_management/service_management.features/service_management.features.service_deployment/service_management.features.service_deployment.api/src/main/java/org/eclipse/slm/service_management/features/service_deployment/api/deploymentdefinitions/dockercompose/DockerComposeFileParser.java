package org.eclipse.slm.service_management.features.service_deployment.api.deploymentdefinitions.dockercompose;

import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOptionNotFoundException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersion;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.docker.compose.DockerComposeDeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.InvalidServiceOfferingDefinitionException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionType;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionValue;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

public final class DockerComposeFileParser {

    private final static Logger LOG = LoggerFactory.getLogger(DockerComposeFileParser.class);

    /** Host port or range of host ports */
    private static final Pattern HOST_PORTS = Pattern.compile("([0-9]{1,5})(?:-([0-9]{1,5}))?");

    /**
     * Set by Service Management or obsolete, therefore not passed on: the project name is the id of the service instance
     * (undeployment finds the containers by it), {@code version} has no meaning for docker compose any more.
     */
    private static final Set<String> IGNORED_TOP_LEVEL_FIELDS = Set.of("name", "version");

    /** Not passed on: with a fixed container name a service offering could be deployed only once per device. */
    private static final Set<String> IGNORED_SERVICE_FIELDS = Set.of("container_name");

    /**
     * Checks that a deployable compose file can be generated from the deployment definition.
     *
     * @throws InvalidDockerComposeFileException if not (HTTP 400)
     */
    public static void validate(DockerComposeDeploymentDefinition deploymentDefinition) {
        mergeComposeFileWithEnvFiles(
                Objects.requireNonNullElse(deploymentDefinition.getComposeFile(), ""),
                Objects.requireNonNullElse(deploymentDefinition.getDotEnvFile(), ""),
                Objects.requireNonNullElse(deploymentDefinition.getEnvFiles(), Map.of()));
    }

    /**
     * Reads a compose file. Fields that Service Management does not change are kept as they are, whether it knows them
     * or not; docker compose on the target decides whether they are valid.
     *
     * @throws InvalidDockerComposeFileException if the content is no compose file (HTTP 400)
     */
    public static DockerComposeFile parseComposeFile(String composeFileContentYaml) {
        var composeFile = DockerComposeYaml.load(composeFileContentYaml);
        var composeFileAsText = DockerComposeYaml.loadAsText(composeFileContentYaml);

        var serviceDefinitions = map(composeFile.get("services"), "services");
        if (serviceDefinitions.isEmpty()) {
            throw new InvalidDockerComposeFileException("The compose file has no services");
        }
        var serviceDefinitionsAsText = map(composeFileAsText.get("services"), "services");
        var services = new LinkedHashMap<String, DockerComposeFileService>();
        serviceDefinitions.forEach((name, definition) -> {
            var place = "services." + name;
            services.put(name, parseService(place, map(definition, place), map(serviceDefinitionsAsText.get(name), place)));
        });

        var additional = without(composeFile, IGNORED_TOP_LEVEL_FIELDS, "");
        additional.keySet().removeAll(Set.of("services", "volumes"));

        return new DockerComposeFile(services, map(composeFile.get("volumes"), "volumes"), additional);
    }

    private static DockerComposeFileService parseService(String place, Map<String, Object> definition,
                                                         Map<String, Object> definitionAsText) {
        var image = definition.get("image");
        if (image instanceof Map || image instanceof List) {
            throw new InvalidDockerComposeFileException(place + ".image must be a string");
        }
        var ports = list(definition.get("ports"), place + ".ports");
        ports.forEach(port -> checkPort(port, place + ".ports"));
        var volumes = list(definition.get("volumes"), place + ".volumes");
        volumes.forEach(volume -> checkVolume(volume, place + ".volumes"));

        var additional = without(definition, IGNORED_SERVICE_FIELDS, place + ".");
        additional.keySet().removeAll(Set.of("image", "ports", "environment", "volumes", "labels", "env_file"));

        return new DockerComposeFileService(
                image == null ? null : image.toString(),
                ports,
                new DockerComposeFileEnvironment(keyValuePairs(definition.get("environment"),
                        definitionAsText.get("environment"), null, place + ".environment")),
                volumes,
                new DockerComposeFileLabels(keyValuePairs(definition.get("labels"),
                        definitionAsText.get("labels"), "", place + ".labels")),
                parseEnvFiles(definition.get("env_file"), place + ".env_file"),
                additional);
    }

    private static Map<String, Object> without(Map<String, Object> definition, Set<String> ignoredFields, String place) {
        var result = new LinkedHashMap<>(definition);
        for (var field : ignoredFields) {
            if (result.containsKey(field)) {
                result.remove(field);
                LOG.info("Field '{}{}' of the compose file is not passed on to the deployment", place, field);
            }
        }
        return result;
    }

    private static Map<String, Object> map(Object value, String place) {
        if (value == null) {
            return new LinkedHashMap<>();
        }
        if (value instanceof Map<?, ?> map) {
            var result = new LinkedHashMap<String, Object>();
            map.forEach((key, entry) -> result.put(key.toString(), entry));
            return result;
        }
        throw new InvalidDockerComposeFileException(place + " must be a mapping");
    }

    private static List<Object> list(Object value, String place) {
        if (value == null) {
            return new ArrayList<>();
        }
        if (value instanceof List<?> list) {
            return new ArrayList<>(list);
        }
        throw new InvalidDockerComposeFileException(place + " must be a list");
    }

    private static void checkPort(Object port, String place) {
        var valid = port instanceof Map<?, ?> longSyntax ? longSyntax.get("target") != null
                : port instanceof String || port instanceof Number;
        if (!valid) {
            throw new InvalidDockerComposeFileException(place + " has an entry that is neither a port mapping like"
                    + " \"8080:80\" nor a mapping with 'target'");
        }
    }

    private static void checkVolume(Object volume, String place) {
        var valid = volume instanceof Map<?, ?> longSyntax ? longSyntax.get("target") != null : volume instanceof String;
        if (!valid) {
            throw new InvalidDockerComposeFileException(place + " has an entry that is neither a volume like"
                    + " \"data:/data\" nor a mapping with 'target'");
        }
    }

    /**
     * Environment variables or labels, defined as mapping or as list of {@code KEY=VALUE}.
     *
     * @param valueWithoutAssignment value of a list entry without {@code =}
     */
    private static Map<String, Object> keyValuePairs(Object value, Object valueAsText, String valueWithoutAssignment,
                                                     String place) {
        var result = new LinkedHashMap<String, Object>();
        if (value instanceof List<?> list) {
            for (var entry : list) {
                if (entry == null || entry instanceof Map || entry instanceof List) {
                    throw new InvalidDockerComposeFileException(place + " has an entry that is not of the form KEY=VALUE");
                }
                var keyValue = entry.toString().split("=", 2);
                result.put(keyValue[0], keyValue.length == 2 ? keyValue[1] : valueWithoutAssignment);
            }
            return result;
        }
        var texts = map(valueAsText, place);
        map(value, place).forEach((key, entry) -> {
            if (entry instanceof Map || entry instanceof List) {
                throw new InvalidDockerComposeFileException(place + "." + key + " must be a single value");
            }
            if (entry == null) {
                result.put(key, "");
            } else {
                // Integers as written in the file: 0022 is not 18
                result.put(key, entry instanceof Double ? entry.toString() : String.valueOf(texts.get(key)));
            }
        });
        return result;
    }

    private static List<DockerComposeFileEnvFile> parseEnvFiles(Object value, String place) {
        var result = new ArrayList<DockerComposeFileEnvFile>();
        for (var entry : value instanceof String ? List.of(value) : list(value, place)) {
            if (entry instanceof String path) {
                result.add(new DockerComposeFileEnvFile(path, true));
            } else if (entry instanceof Map<?, ?> longSyntax && longSyntax.get("path") instanceof String path) {
                result.add(new DockerComposeFileEnvFile(path, !Boolean.FALSE.equals(longSyntax.get("required"))));
            } else {
                throw new InvalidDockerComposeFileException(place + " has an entry that is neither a file name nor a"
                        + " mapping with 'path'");
            }
        }
        return result;
    }

    /** Splits the short syntax of a port or volume at the colons outside of ${...} and [...] (IPv6 address). */
    static List<String> splitShortSyntax(String shortSyntax) {
        var parts = new ArrayList<String>();
        var part = new StringBuilder();
        var depth = 0;
        for (var character : shortSyntax.toCharArray()) {
            if (character == '{' || character == '[') {
                depth++;
            } else if (character == '}' || character == ']') {
                depth--;
            }
            if (character == ':' && depth == 0) {
                parts.add(part.toString());
                part.setLength(0);
            } else {
                part.append(character);
            }
        }
        parts.add(part.toString());
        return parts;
    }

    public static DockerComposeFile generateDeployableComposeFileForServiceOffering(
            ServiceOfferingVersion serviceOfferingVersion,
            Collection<ServiceOptionValue> serviceOptionValues)
            throws ServiceOptionNotFoundException, InvalidServiceOfferingDefinitionException {
        if (!(serviceOfferingVersion.getDeploymentDefinition() instanceof DockerComposeDeploymentDefinition)) {
            throw new InvalidServiceOfferingDefinitionException("Compose file can only be generated for DockerComposeDeploymentDefinition and not for '"
                    + serviceOfferingVersion.getDeploymentDefinition().getClass() + "'");
        }
        var deploymentDefinition = (DockerComposeDeploymentDefinition) serviceOfferingVersion.getDeploymentDefinition();
        var composeFileContent = deploymentDefinition.getComposeFile();

        // Filter service option values by service option type
        var envVarServiceOptionValues =
                serviceOfferingVersion.filterServiceOptionValuesByOptionType(serviceOptionValues,
                        ServiceOptionType.ENVIRONMENT_VARIABLE);
        var portMappingsServiceOptionValues =
                serviceOfferingVersion.filterServiceOptionValuesByOptionType(serviceOptionValues,
                        ServiceOptionType.PORT_MAPPING);
        var volumeServiceOptionValues =
                serviceOfferingVersion.filterServiceOptionValuesByOptionType(serviceOptionValues,
                        ServiceOptionType.VOLUME);
        var labelServiceOptionValues =
                serviceOfferingVersion.filterServiceOptionValuesByOptionType(serviceOptionValues,
                        ServiceOptionType.LABEL);

        // 1) Replace variable values in .env file with values from service options
        var dotEnvFile = deploymentDefinition.getDotEnvFile();
        dotEnvFile = DockerComposeFileParser.replaceServiceOptionValuesInEnvFile(dotEnvFile, envVarServiceOptionValues, serviceOfferingVersion);
        // 2) Replace variable values in env files (e.g. env.list) with values from service options
        var envFiles = new HashMap<String, String>();
        for (var envFile : deploymentDefinition.getEnvFiles().entrySet()) {
            envFiles.put(envFile.getKey(), DockerComposeFileParser
                    .replaceServiceOptionValuesInEnvFile(envFile.getValue(), envVarServiceOptionValues, serviceOfferingVersion));
        }
        // 3) Merge .env and other env files with compose file
        var composeFile = DockerComposeFileParser.mergeComposeFileWithEnvFiles(composeFileContent, dotEnvFile, envFiles);

        // 4) Replace service option values in compose file...
        // 4.1) ...  for volumes
        composeFile = DockerComposeFileParser.replaceServiceOptionValuesForVolumes(volumeServiceOptionValues, composeFile);
        // 4.2) ...  for port mappings
        composeFile = DockerComposeFileParser.replaceServiceOptionValuesForPortMappings(portMappingsServiceOptionValues, composeFile);
        // 4.3) ...  for labels
        composeFile = DockerComposeFileParser.replaceServiceOptionValuesForLabels(labelServiceOptionValues, composeFile);
        // 4.4) ...  for environment variables
        composeFile = DockerComposeFileParser.replaceServiceOptionValuesForEnvironmentVariables(envVarServiceOptionValues, composeFile);

        return composeFile;
    }

    public static String replaceServiceOptionValuesInEnvFile(
            String envFile, List<ServiceOptionValue> serviceOptionValues, ServiceOfferingVersion serviceOfferingVersion)
            throws ServiceOptionNotFoundException {
        var newEnvFile = "";

        // Parse key value pairs from env files
        var envFileKeyValuePairs = DockerComposeFileParser.getKeyValuePairs(envFile);
        for (var serviceOptionValue : serviceOptionValues) {
            var serviceOption =  serviceOfferingVersion.getServiceOptionOfValue(serviceOptionValue);
            if (envFileKeyValuePairs.containsKey(serviceOption.getKey()))
            {
                envFileKeyValuePairs.put(serviceOption.getKey(), serviceOptionValue.getValue());
            }
        }

        // Generate env file from key value pairs
        for (var envFileKeyValuePair : envFileKeyValuePairs.entrySet()) {
            newEnvFile += envFileKeyValuePair.getKey() + "=" + envFileKeyValuePair.getValue() + "\n";
        }

        return newEnvFile;
    }

    public static DockerComposeFile mergeComposeFileWithEnvFiles(String composeFileYaml, String dotEnvFile, Map<String, String> envFiles) {
        // Replace variables from .env file in docker compose file content string
        var dotEnvVariables = DockerComposeFileParser.getKeyValuePairs(dotEnvFile);
        for (var dotEnvVariable : dotEnvVariables.entrySet())
        {
            composeFileYaml = composeFileYaml.replace("${" + dotEnvVariable.getKey() + "}", dotEnvVariable.getValue().toString());
        }

        // Parse docker compose file content
        var dockerComposeFile = parseComposeFile(composeFileYaml);

        // Parse key value pairs from env files
        var envFileKeyValuePairs = new HashMap<String, Map<String, Object>>();
        for (var envFile : envFiles.entrySet())
        {
            var keyValuePairs = DockerComposeFileParser.getKeyValuePairs(envFile.getValue());
            envFileKeyValuePairs.put(envFile.getKey(), keyValuePairs);
        }

        // Replace env_file sections of services with corresponding content of env file
        for (var serviceEntry : dockerComposeFile.getServices().entrySet())
        {
            var dockerComposeService = serviceEntry.getValue();
            for (var envFileReference : dockerComposeService.getEnvFiles())
            {
                var path = envFileReference.getPath();
                var keyValuePairs = envFileKeyValuePairs.getOrDefault(path,
                        envFileKeyValuePairs.get(path.startsWith("./") ? path.substring(2) : path));
                if (keyValuePairs != null)
                {
                    dockerComposeService.getEnvironment().putAll(keyValuePairs);
                }
                else if (envFileReference.getRequired())
                {
                    throw new InvalidDockerComposeFileException("Env file '" + path + "' referenced in service '"
                            + serviceEntry.getKey() + "', but the env file is not part of the service offering version");
                }
            }
            dockerComposeService.setEnvFiles(new ArrayList<>());
        }

        return dockerComposeFile;
    }

    public static Map<String, Object> getKeyValuePairs(String input)
    {
        var result = new HashMap<String, Object>();

        var lines = input.split("\\R");
        for (var line : lines)
        {
            if (!line.isBlank() && !line.startsWith("#"))
            {
                String[] kv = line.split("=", 2);
                result.put(kv[0].trim(), kv.length == 2 ? kv[1].trim() : "");
            }
        }

        return result;
    }

    public static DockerComposeFile replaceServiceOptionValuesForVolumes(List<ServiceOptionValue> serviceOptionValues, DockerComposeFile dockerComposeFile) {
        for (var service : dockerComposeFile.getServices().entrySet())
        {
            service.getValue().setVolumes(service.getValue().getVolumes().stream()
                    .map(volume -> findServiceOptionValue(serviceOptionValues, service.getKey(), getVolumeTarget(volume))
                            .map(serviceOptionValue -> withVolumeSource(volume, String.valueOf(serviceOptionValue.getValue())))
                            .orElse(volume))
                    .toList());
        }

        return dockerComposeFile;
    }

    private static Optional<ServiceOptionValue> findServiceOptionValue(List<ServiceOptionValue> serviceOptionValues,
                                                                       String relation, String key) {
        var serviceOptionId = relation + "|" + key;
        return serviceOptionValues.stream().filter(sov -> sov.getServiceOptionId().equals(serviceOptionId)).findAny();
    }

    private static String getVolumeTarget(Object volume) {
        return volume instanceof Map<?, ?> longSyntax ? String.valueOf(longSyntax.get("target"))
                : new DockerComposeFileVolume(volume.toString()).getTarget();
    }

    /** The volume with another source; everything else (e.g. read-only) stays. */
    private static Object withVolumeSource(Object volume, String source) {
        if (volume instanceof Map<?, ?> longSyntax) {
            var type = DockerComposeFileVolume.typeOfSource(source).getVolumeType();
            var result = map(longSyntax, "volumes");
            if (!type.equals(result.put("type", type))) {
                // Options of the other type
                result.keySet().removeAll(Set.of("bind", "volume", "tmpfs"));
            }
            result.put("source", source);
            return result;
        }
        var shortSyntax = new DockerComposeFileVolume(volume.toString());
        shortSyntax.setSource(source);
        return shortSyntax.toVolumeString();
    }

    public static DockerComposeFile replaceServiceOptionValuesForLabels(List<ServiceOptionValue> serviceOptionValues, DockerComposeFile dockerComposeFile) {
        for (var service : dockerComposeFile.getServices().entrySet())
        {
            for (var labelEntry : service.getValue().getLabels().entrySet()) {
                var labelVal = labelEntry.getValue();
                var serviceOptionId = service.getKey() + "|" + labelEntry.getKey();
                var optionalServiceOptionValue = serviceOptionValues
                        .stream().filter(sov -> sov.getServiceOptionId().equals(serviceOptionId)).findAny();
                if (optionalServiceOptionValue.isPresent())
                {
                    var serviceOptionValue = optionalServiceOptionValue.get();
                    service.getValue().getLabels().put(labelEntry.getKey(), serviceOptionValue.getValue());
                }
            }
        }

        return dockerComposeFile;
    }

    public static DockerComposeFile replaceServiceOptionValuesForEnvironmentVariables(List<ServiceOptionValue> serviceOptionValues, DockerComposeFile dockerComposeFile) {
        for (var service : dockerComposeFile.getServices().entrySet()) {
            for (var envVarEntry : service.getValue().getEnvironment().entrySet()) {
                var serviceOptionId = service.getKey() + "|" + envVarEntry.getKey();
                var optionalServiceOptionValue = serviceOptionValues
                        .stream().filter(sov -> sov.getServiceOptionId().equals(serviceOptionId)).findAny();
                if (optionalServiceOptionValue.isPresent()) {
                    var serviceOptionValue = optionalServiceOptionValue.get();
                    service.getValue().getEnvironment().put(envVarEntry.getKey(), serviceOptionValue.getValue());
                }
            }
        }

        return dockerComposeFile;
    }

    public static DockerComposeFile replaceServiceOptionValuesForPortMappings(List<ServiceOptionValue> serviceOptionValues, DockerComposeFile dockerComposeFile) {
        for (var service : dockerComposeFile.getServices().entrySet())
        {
            service.getValue().setPorts(service.getValue().getPorts().stream()
                    .map(port -> findServiceOptionValue(serviceOptionValues, service.getKey(), getContainerPort(port))
                            .map(serviceOptionValue -> withHostPort(port, String.valueOf(serviceOptionValue.getValue())))
                            .orElse(port))
                    .toList());
        }

        return dockerComposeFile;
    }

    /** Container port, with the protocol if the entry has one other than the default in long syntax (e.g. 53/udp). */
    private static String getContainerPort(Object port) {
        if (port instanceof Map<?, ?> longSyntax) {
            var protocol = longSyntax.get("protocol");
            return longSyntax.get("target") + (protocol == null || "tcp".equals(protocol) ? "" : "/" + protocol);
        }
        return splitShortSyntax(port.toString()).getLast();
    }

    /** The port mapping with another host port; everything else (e.g. the host IP) stays. */
    private static Object withHostPort(Object port, String hostPort) {
        if (port instanceof Map<?, ?> longSyntax) {
            var result = map(longSyntax, "ports");
            result.put("published", hostPort);
            return result;
        }
        var parts = splitShortSyntax(port.toString());
        var hostIp = parts.size() > 2 ? String.join(":", parts.subList(0, parts.size() - 2)) + ":" : "";
        return hostIp + hostPort + ":" + parts.getLast();
    }

    public static HashMap<String, String> getServiceMetaData(DockerComposeFile deployableComposeFile) {
        var serviceMetaData = new HashMap<String, String>();

        return serviceMetaData;
    }

    /** The published host ports. Ports docker chooses itself or that depend on a variable of the target are not included. */
    public static List<Integer> getServicePorts(DockerComposeFile deployableComposeFile) {
        var exposedPorts = new ArrayList<Integer>();
        for (var service : deployableComposeFile.getServices().values()) {
            for (var port : service.getPorts()) {
                exposedPorts.addAll(getHostPorts(port));
            }
        }

        return exposedPorts;
    }

    private static List<Integer> getHostPorts(Object port) {
        String hostPorts;
        if (port instanceof Map<?, ?> longSyntax) {
            hostPorts = String.valueOf(longSyntax.get("published"));
        } else {
            var parts = splitShortSyntax(port.toString());
            hostPorts = parts.size() < 2 ? "" : parts.get(parts.size() - 2);
        }
        var matcher = HOST_PORTS.matcher(hostPorts);
        if (!matcher.matches()) {
            return List.of();
        }
        var first = Integer.parseInt(matcher.group(1));
        var last = matcher.group(2) == null ? first : Integer.parseInt(matcher.group(2));
        return IntStream.rangeClosed(first, Math.min(last, 65535)).boxed().toList();
    }
}
