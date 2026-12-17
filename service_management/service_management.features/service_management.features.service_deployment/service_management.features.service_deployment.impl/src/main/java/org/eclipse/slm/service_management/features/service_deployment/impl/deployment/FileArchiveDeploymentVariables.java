package org.eclipse.slm.service_management.features.service_deployment.impl.deployment;

import org.eclipse.slm.common.minio.client.MinioClient;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersion;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOptionNotFoundException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.InvalidServiceOfferingDefinitionException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.filearchive.FileArchiveDeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionValue;

import java.time.Duration;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Playbook variables of a {@code FILE_ARCHIVE} service offering version, for every job that rolls out a version
 * (deploy, update, rollback): the offering-specific {@code variables} and {@code secretVariables} (service option
 * references substituted) plus the variables of the core; those win over offering-specific ones with the same name.
 * The pre-signed URL is created on every call, so call it when the job is submitted.
 */
public final class FileArchiveDeploymentVariables {

    private static final Pattern OPTION_REFERENCE = Pattern.compile("\\$\\{([^}]+)}");
    private static final String BUCKET = "slm";
    private static final Duration URL_VALIDITY = Duration.ofMinutes(60);

    private FileArchiveDeploymentVariables() {
    }

    public static void add(MinioClient minioClient,
                           ServiceOfferingVersion serviceOfferingVersion,
                           Collection<ServiceOptionValue> serviceOptionValues,
                           UUID serviceId,
                           String serviceName,
                           Map<String, Object> vars,
                           Map<String, String> secretVars)
            throws InvalidServiceOfferingDefinitionException, ServiceOptionNotFoundException {
        add(minioClient, serviceOfferingVersion, serviceOptionValues, serviceId, serviceName, vars, secretVars, Set.of());
    }

    /**
     * Like {@link #add(MinioClient, ServiceOfferingVersion, Collection, UUID, String, Map, Map)}; the options with the
     * given ids hold a client secret ({@link ServiceInstanceClientCredentialsIssuer.ClientSecretScope#optionIds()}):
     * they may be referenced in {@code secretVariables} only, a reference in {@code variables} (sent as normal,
     * stored job variable) is an invalid definition.
     */
    public static void add(MinioClient minioClient,
                           ServiceOfferingVersion serviceOfferingVersion,
                           Collection<ServiceOptionValue> serviceOptionValues,
                           UUID serviceId,
                           String serviceName,
                           Map<String, Object> vars,
                           Map<String, String> secretVars,
                           Set<String> secretOptionIds)
            throws InvalidServiceOfferingDefinitionException, ServiceOptionNotFoundException {
        var archive = (FileArchiveDeploymentDefinition) serviceOfferingVersion.getDeploymentDefinition();
        if (archive.getArchivePath().isEmpty()) {
            throw new InvalidServiceOfferingDefinitionException("No archive uploaded to service offering version '"
                    + serviceOfferingVersion.getVersion() + "'");
        }
        var optionValues = new HashMap<String, String>();
        var nonSecretOptionValues = new HashMap<String, String>();
        var secretOptionKeys = new HashSet<String>();
        for (var optionValue : serviceOptionValues) {
            var key = serviceOfferingVersion.getServiceOptionOfValue(optionValue).getKey();
            optionValues.put(key, String.valueOf(optionValue.getValue()));
            if (secretOptionIds.contains(optionValue.getServiceOptionId())) {
                secretOptionKeys.add(key);
            } else {
                nonSecretOptionValues.put(key, String.valueOf(optionValue.getValue()));
            }
        }
        for (var variable : archive.getVariables().entrySet()) {
            var value = variable.getValue();
            if (value instanceof String text) {
                var secretReference = referencedKeys(text).stream().filter(secretOptionKeys::contains).findFirst();
                if (secretReference.isPresent()) {
                    throw new InvalidServiceOfferingDefinitionException("Variable '" + variable.getKey()
                            + "' references service option '" + secretReference.get() + "', which holds a client "
                            + "secret: reference it in secretVariables");
                }
                vars.put(variable.getKey(), substituteOptionValues(text, nonSecretOptionValues));
            } else {
                vars.put(variable.getKey(), value);
            }
        }
        for (var variable : archive.getSecretVariables().entrySet()) {
            secretVars.put(variable.getKey(), substituteOptionValues(variable.getValue(), optionValues));
        }
        vars.put("service_id", serviceId.toString());
        vars.put("service_name", serviceName);
        vars.put("service_version", serviceOfferingVersion.getVersion());
        vars.put("artifact_sha256", archive.getSha256());
        vars.put("artifact_filename", archive.getArchiveFilename());
        vars.put("archive_type", archive.getArchiveType());
        secretVars.put("artifact_url", minioClient.getPresignedGetUrl(BUCKET, archive.getArchivePath(), URL_VALIDITY));
    }

    /** Keys of the service options referenced as {@code ${<service option key>}} in the text. */
    static Set<String> referencedKeys(String text) {
        var keys = new HashSet<String>();
        var matcher = OPTION_REFERENCE.matcher(text);
        while (matcher.find()) {
            keys.add(matcher.group(1));
        }
        return keys;
    }

    /** Replaces {@code ${<service option key>}} by the value of the order; an unknown key is an invalid definition. */
    static String substituteOptionValues(String text, Map<String, String> optionValues) throws InvalidServiceOfferingDefinitionException {
        var matcher = OPTION_REFERENCE.matcher(text);
        var result = new StringBuilder();
        while (matcher.find()) {
            var value = optionValues.get(matcher.group(1));
            if (value == null) {
                throw new InvalidServiceOfferingDefinitionException("No value of service option '" + matcher.group(1) + "' for variable");
            }
            matcher.appendReplacement(result, Matcher.quoteReplacement(value));
        }
        matcher.appendTail(result);
        return result.toString();
    }
}
