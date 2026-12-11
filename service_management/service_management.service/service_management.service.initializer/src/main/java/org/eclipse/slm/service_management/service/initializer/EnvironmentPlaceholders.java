package org.eclipse.slm.service_management.service.initializer;

import java.util.List;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Replaces placeholders {@code ${NAME}} by the environment variable {@code NAME} of the initializer, so that
 * credentials need not be part of the init configuration (installer configuration, content repositories).
 */
final class EnvironmentPlaceholders {

    private static final Pattern PLACEHOLDER = Pattern.compile("\\$\\{([A-Za-z_][A-Za-z0-9_]*)}");

    private EnvironmentPlaceholders() {
    }

    /**
     * @param value       value with placeholders, may be {@code null}
     * @param environment lookup of the environment variables
     * @param missing     receives the names of the variables that are not set (their placeholders stay unchanged)
     * @return the value with the placeholders of all set variables replaced
     */
    static String resolve(String value, Function<String, String> environment, List<String> missing) {
        if (value == null) {
            return null;
        }
        var matcher = PLACEHOLDER.matcher(value);
        var result = new StringBuilder();
        while (matcher.find()) {
            var replacement = environment.apply(matcher.group(1));
            if (replacement == null || replacement.isEmpty()) {
                missing.add(matcher.group(1));
                replacement = matcher.group();
            }
            matcher.appendReplacement(result, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(result);
        return result.toString();
    }
}
