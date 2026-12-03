package org.eclipse.slm.ansible_service.api;

import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Version of the playbook contract of the ansible_service: the extra vars a playbook receives ({@code slm.*},
 * {@code slm_secrets.*}, {@code slm.resource_ids}), the inventory groups, the results a playbook reports
 * ({@code set_stats}, {@code slm_secret_outputs}) and the execution environment image model.
 *
 * <p>The version has the form {@code MAJOR.MINOR}. A major change breaks existing playbooks, a minor change only adds
 * to the contract. A capability declares the contract its playbooks were written for ({@code "playbookContract"} in
 * its {@code capability.json}); it is compatible if its major equals {@link #MAJOR} and its minor is at most
 * {@link #MINOR}.
 */
public final class PlaybookContract {

    public static final int MAJOR = 1;

    public static final int MINOR = 0;

    /** The playbook contract this version of SLM supports, e.g. {@code 1.0}. */
    public static final String VERSION = MAJOR + "." + MINOR;

    private static final Pattern FORMAT = Pattern.compile("(0|[1-9]\\d{0,5})\\.(0|[1-9]\\d{0,5})");

    private PlaybookContract() {
    }

    /** Parsed {@code MAJOR.MINOR} version. */
    public record Version(int major, int minor) {
        @Override
        public String toString() {
            return major + "." + minor;
        }
    }

    /**
     * @return the parsed version, empty if {@code value} is null or not of the form {@code MAJOR.MINOR}
     */
    public static Optional<Version> parse(String value) {
        if (value == null) {
            return Optional.empty();
        }
        var matcher = FORMAT.matcher(value.trim());
        if (!matcher.matches()) {
            return Optional.empty();
        }
        return Optional.of(new Version(Integer.parseInt(matcher.group(1)), Integer.parseInt(matcher.group(2))));
    }

    /**
     * @return true if a capability written for contract {@code capability} runs on a service that supports
     * {@code service}: same major and capability minor not greater than service minor
     */
    public static boolean isCompatible(Version capability, Version service) {
        return capability.major() == service.major() && capability.minor() <= service.minor();
    }

    /**
     * @return true if {@code value} is a valid version compatible with the contract of this SLM version
     */
    public static boolean isSupported(String value) {
        return parse(value).map(v -> isCompatible(v, new Version(MAJOR, MINOR))).orElse(false);
    }
}
