package org.eclipse.slm.resource_management.common.target_runtime;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Picks the runner image of an Ansible action for its targets from the action's image variants
 * ({@code images: [{image, requires}]}).
 *
 * <p>Rules:
 * <ul>
 *   <li>No variants: the action's {@code image} is used ({@link ImageSelection.Status#UNCONSTRAINED}).</li>
 *   <li>No targets (the job connects to no host): the action's {@code image} as well.</li>
 *   <li>A target without target runtime: {@link ImageSelection.Status#NOT_PROFILED}.</li>
 *   <li>Otherwise the first variant that fits every target ({@link ImageSelection.Status#SELECTED}), or
 *       {@link ImageSelection.Status#INCOMPATIBLE}. The action's {@code image} is no fallback: it is only there for
 *       versions of SLM that do not know variants.</li>
 * </ul>
 *
 * <p>A variant fits a target if every key of {@code requires} is met. Each key holds a list of alternatives (any one
 * suffices); an alternative is a comma-separated list of clauses that all have to hold (see
 * {@link VersionRequirement}). Key {@value TargetRuntime#FACT_PYTHON} is met if one of the target's interpreters
 * matches; the other keys are the facts of {@link TargetRuntime#facts()} ({@code os_id}, {@code os_version_id},
 * {@code architecture}, {@code init_system}, {@code systemd_version}). A fact the target did not report, an unknown
 * key and an invalid requirement are not met.
 */
public final class ImageSelector {

    private static final Logger LOG = LoggerFactory.getLogger(ImageSelector.class);

    private ImageSelector() {
    }

    /**
     * @param image       the action's own image (may be null)
     * @param variants    the action's image variants (may be null or empty)
     * @param runtimes    target runtimes of the profiled targets
     * @param notProfiled targets without target runtime
     */
    public static ImageSelection select(String image, List<ImageVariant> variants, Collection<TargetRuntime> runtimes,
                                        Collection<UUID> notProfiled) {
        if (variants == null || variants.isEmpty()) {
            return ImageSelection.unconstrained(image);
        }
        if (notProfiled != null && !notProfiled.isEmpty()) {
            return ImageSelection.notProfiled("The target runtime of resource(s) "
                    + notProfiled.stream().map(UUID::toString).sorted().collect(Collectors.joining(", "))
                    + " is not known yet (device not profiled); the probe has to run first");
        }
        if (runtimes == null || runtimes.isEmpty()) {
            return ImageSelection.unconstrained(image);
        }
        for (var variant : variants) {
            if (variant.image() == null || variant.image().isBlank()) {
                continue;
            }
            if (runtimes.stream().allMatch(runtime -> fits(variant, runtime))) {
                return ImageSelection.selected(variant.image());
            }
        }
        var offered = runtimes.stream()
                .filter(runtime -> variants.stream().noneMatch(variant -> fits(variant, runtime)))
                .map(ImageSelector::describe)
                .collect(Collectors.joining("; "));
        if (offered.isEmpty()) {
            // every target fits some variant, but no variant fits all of them
            offered = runtimes.stream().map(ImageSelector::describe).collect(Collectors.joining("; "));
        }
        return ImageSelection.incompatible("No image of the action fits the target(s). Required: "
                + variants.stream().map(ImageSelector::describe).collect(Collectors.joining(" or "))
                + ". Found: " + offered);
    }

    /** True if the target meets all requirements of the variant. */
    public static boolean fits(ImageVariant variant, TargetRuntime runtime) {
        for (var requirement : variant.requires().entrySet()) {
            if (!meets(requirement.getKey(), requirement.getValue(), runtime)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Checks the requirements of all variants.
     *
     * @throws IllegalArgumentException with the reason if a variant has no image, an unknown key or an invalid
     *                                  requirement
     */
    public static void validate(List<ImageVariant> variants) {
        if (variants == null) {
            return;
        }
        for (var variant : variants) {
            if (variant == null || variant.image() == null || variant.image().isBlank()) {
                throw new IllegalArgumentException("every entry of 'images' needs an 'image'");
            }
            for (var requirement : variant.requires().entrySet()) {
                if (!isKnownKey(requirement.getKey())) {
                    throw new IllegalArgumentException("unknown requirement '" + requirement.getKey() + "' of image '"
                            + variant.image() + "'");
                }
                if (requirement.getValue() == null || requirement.getValue().isEmpty()) {
                    throw new IllegalArgumentException("requirement '" + requirement.getKey() + "' of image '"
                            + variant.image() + "' has no values");
                }
                requirement.getValue().forEach(VersionRequirement::parse);
            }
        }
    }

    private static boolean isKnownKey(String key) {
        return TargetRuntime.FACT_PYTHON.equals(key) || List.of("os_id", "os_version_id", "architecture",
                "init_system", "systemd_version").contains(key);
    }

    private static boolean meets(String key, List<String> alternatives, TargetRuntime runtime) {
        if (alternatives == null || alternatives.isEmpty()) {
            return false;
        }
        List<String> actualValues;
        if (TargetRuntime.FACT_PYTHON.equals(key)) {
            actualValues = runtime.pythonVersions();
        } else {
            var value = runtime.facts().get(key);
            actualValues = value == null ? List.of() : List.of(value);
        }
        for (var alternative : alternatives) {
            VersionRequirement requirement;
            try {
                requirement = VersionRequirement.parse(alternative);
            } catch (IllegalArgumentException e) {
                LOG.warn("Ignoring requirement {}: {}", key, e.getMessage());
                continue;
            }
            if (actualValues.stream().anyMatch(requirement::matches)) {
                return true;
            }
        }
        return false;
    }

    private static String describe(ImageVariant variant) {
        if (variant.requires().isEmpty()) {
            return "any target";
        }
        return variant.requires().entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(e -> e.getKey() + " " + String.join(" | ", e.getValue()))
                .collect(Collectors.joining(" and "));
    }

    private static String describe(TargetRuntime runtime) {
        var parts = new ArrayList<String>();
        var versions = runtime.pythonVersions();
        parts.add("python " + (versions.isEmpty() ? "none" : String.join(", ", versions)));
        runtime.facts().forEach((key, value) -> parts.add(key + " " + value));
        return "resource " + runtime.resourceId() + ": " + String.join(", ", parts);
    }
}
