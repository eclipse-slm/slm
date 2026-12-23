package org.eclipse.slm.resource_management.features.capabilities;


import org.eclipse.slm.resource_management.features.capabilities.model.*;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.ActionConfigParameter;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.ActionConfigParameterValueType;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.ActionType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.*;
import java.util.stream.Collectors;

public class CapabilityUtil {

    private final static Logger LOG = LoggerFactory.getLogger(CapabilityUtil.class);

    private static Map<String, String> getConfigParameterFilteredBySecret(
            Capability capability,
            Map<String, String> configParameter,
            Boolean expectedSecretPropertyValue
    ) {
        List<ActionConfigParameter> secretConfigParameters = capability
                .getActions()
                .get(ActionType.INSTALL)
                .getConfigParameters()
                .stream()
                .filter(cp -> cp.getSecret() == expectedSecretPropertyValue)
                .collect(Collectors.toList());

        List<String> nonSecretConfigParameterNames = secretConfigParameters
                .stream()
                .map(nscp -> nscp.getName())
                .collect(Collectors.toList());

        return configParameter
                .entrySet()
                .stream()
                .filter(cp-> nonSecretConfigParameterNames.contains(cp.getKey()))
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    public static Map<String, String> getSecretConfigParameter(
            Capability capability,
            Map<String, String> configParameter
    ) {
        return CapabilityUtil.getConfigParameterFilteredBySecret(capability, configParameter, true);
    }

    public static Map<String, String> getNonSecretConfigParameter(
            Capability capability,
            Map<String, String> configParameter
    ) {
        return CapabilityUtil.getConfigParameterFilteredBySecret(capability, configParameter, false);
    }

    /**
     * The parameters without those the capability marks as secret: these are only stored in Vault. Parameters the
     * capability does not define are kept.
     */
    public static Map<String, String> withoutSecretConfigParameter(
            Capability capability,
            Map<String, String> configParameter
    ) {
        var result = new HashMap<>(configParameter);
        var installAction = capability.getActions().get(ActionType.INSTALL);
        if (installAction != null) {
            installAction.getConfigParameters().stream()
                    .filter(ActionConfigParameter::getSecret)
                    .forEach(parameter -> result.remove(parameter.getName()));
        }
        return result;
    }

    public static Map<String, String> getCustomMeta(Map<String, String> serviceMeta) throws IllegalAccessException {
        List<String> staticFieldNames = new ArrayList<>();
        for (Field field : CapabilityService.class.getDeclaredFields()) {
            if (field.getType().equals(String.class) && Modifier.isStatic(field.getModifiers())) {
                String metaKey = (String) field.get(null);
                staticFieldNames.add(metaKey);
            }
        }

        Map<String, String> customMeta = serviceMeta
                .entrySet()
                .stream()
                .filter(set -> !staticFieldNames.contains(set.getKey()))
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));

        return customMeta;
    }

    /**
     * Completes the given values of the INSTALL action with the default value of every non-secret config parameter
     * the caller did not send (a value the caller sent, even an empty one, is kept). Callers without an
     * installation dialog (API, automatic installation, change requests) thus get the defaults of the definition,
     * like the dialog of the UI prefills them.
     */
    public static Map<String, String> withDefaultConfigParameters(
            Capability capability,
            Map<String, String> configParameter
    ) {
        var result = new java.util.HashMap<String, String>();
        if (configParameter != null) {
            result.putAll(configParameter);
        }
        var installAction = capability.getActions() == null ? null : capability.getActions().get(ActionType.INSTALL);
        if (installAction == null) {
            return result;
        }
        for (var parameter : installAction.getConfigParameters()) {
            if (!parameter.getSecret() && parameter.getDefaultValue() != null) {
                result.putIfAbsent(parameter.getName(), parameter.getDefaultValue());
            }
        }
        return result;
    }

    public static Optional<Integer> getServicePortFromConfigParameter(
            Capability capability,
            Map<String, String> configParameter
    ) {
        Optional<ActionConfigParameter> optionalServicePortConfigParamDefinition = capability
                .getActions()
                .get(ActionType.INSTALL)
                .getConfigParameters()
                .stream()
                .filter(cp -> cp.getValueType().equals(ActionConfigParameterValueType.SERVICE_PORT))
                .findFirst();

        if(optionalServicePortConfigParamDefinition.isEmpty())
            return Optional.empty();

        ActionConfigParameter servicePortConfigParamDefinition = optionalServicePortConfigParamDefinition.get();
        String servicePort = configParameter.get(servicePortConfigParamDefinition.getName());

        if(servicePort == null)
            return Optional.empty();

        return Optional.of(Integer.valueOf(servicePort)
        );
    }
}
