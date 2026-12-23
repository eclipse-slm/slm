package org.eclipse.slm.service_management.features.autonomy_policies.impl;

import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicySpec.VersionJump;

import java.math.BigInteger;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Firmware version {@code major.minor.patch}, for the limit of an autonomy policy. Accepts a leading "v", missing minor
 * or patch (0), a pre-release ("-rc.1") and build metadata ("+build"). Anything else, e.g. four numbers, cannot be
 * compared.
 */
record FirmwareVersion(BigInteger major, BigInteger minor, BigInteger patch, String preRelease) {

    private static final Pattern PATTERN = Pattern.compile("[vV]?(\\d{1,18})(?:\\.(\\d{1,18}))?(?:\\.(\\d{1,18}))?"
            + "(?:-([0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*))?(?:\\+[0-9A-Za-z.-]+)?");

    static Optional<FirmwareVersion> parse(String text) {
        var matcher = PATTERN.matcher(text == null ? "" : text.trim());
        if (!matcher.matches()) {
            return Optional.empty();
        }
        return Optional.of(new FirmwareVersion(number(matcher.group(1)), number(matcher.group(2)),
                number(matcher.group(3)), matcher.group(4)));
    }

    private static BigInteger number(String digits) {
        return digits == null ? BigInteger.ZERO : new BigInteger(digits);
    }

    /**
     * Why a person has to decide on the update, empty if it is a step to a newer release no larger than {@code max}.
     * In doubt a person decides: unknown or unreadable versions, pre-releases, the same version and downgrades.
     */
    static Optional<String> violation(String from, String to, VersionJump max) {
        if (from == null || from.isBlank()) {
            return Optional.of("The current firmware version is unknown");
        }
        if (to == null || to.isBlank()) {
            return Optional.of("The new firmware version is unknown");
        }
        var current = parse(from);
        var target = parse(to);
        if (current.isEmpty() || target.isEmpty()) {
            return Optional.of("Firmware version '" + (current.isEmpty() ? from : to)
                    + "' cannot be compared (expected major.minor.patch)");
        }
        var step = "Firmware update from " + from + " to " + to;
        if (target.get().preRelease() != null) {
            return Optional.of(step + " installs a pre-release");
        }
        var jump = current.get().jumpTo(target.get());
        if (jump.isEmpty()) {
            return Optional.of(step + " is not an update to a newer version");
        }
        if (max == null) {
            return Optional.of("The envelope sets no maxVersionJump for firmware");
        }
        return jump.get().compareTo(max) <= 0 ? Optional.empty()
                : Optional.of(step + " is a " + jump.get() + " jump, the envelope allows at most " + max);
    }

    /** Empty if the target is not newer. The target is a release. */
    private Optional<VersionJump> jumpTo(FirmwareVersion target) {
        var byMajor = target.major.compareTo(major);
        var byMinor = target.minor.compareTo(minor);
        var byPatch = target.patch.compareTo(patch);
        if (byMajor != 0) {
            return byMajor > 0 ? Optional.of(VersionJump.MAJOR) : Optional.empty();
        }
        if (byMinor != 0) {
            return byMinor > 0 ? Optional.of(VersionJump.MINOR) : Optional.empty();
        }
        // from a pre-release to its release is a patch
        return byPatch > 0 || byPatch == 0 && preRelease != null ? Optional.of(VersionJump.PATCH) : Optional.empty();
    }
}
