package org.eclipse.slm.resource_management.common.target_runtime;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ImageSelectorTest {

    private static final String DEFAULT = "ghcr.io/x/ee:1.0.0";
    private static final String LEGACY = "ghcr.io/x/ee-legacy:1.0.0";

    /** The variants of slm-dc-systemd-service: ansible-core 2.22 for Python >= 3.9, 2.16 for 2.7 and 3.6-3.8. */
    private static final List<ImageVariant> VARIANTS = List.of(
            new ImageVariant(DEFAULT, Map.of("python", List.of(">=3.9"))),
            new ImageVariant(LEGACY, Map.of("python", List.of("2.7", ">=3.6,<3.9"))));

    private static TargetRuntime runtime(String... pythonVersions) {
        return new TargetRuntime(UUID.randomUUID(),
                Arrays.stream(pythonVersions).map(v -> new TargetRuntime.PythonInterpreter("/usr/bin/python", v)).toList(),
                "debian", "12", null, "aarch64", "systemd", "252", Instant.now());
    }

    private static ImageSelection select(TargetRuntime... runtimes) {
        return ImageSelector.select(DEFAULT, VARIANTS, List.of(runtimes), List.of());
    }

    @Test
    void python313GetsTheDefaultImage() {
        assertThat(select(runtime("3.13.1"))).isEqualTo(ImageSelection.selected(DEFAULT));
    }

    @Test
    void python36GetsTheLegacyImage() {
        assertThat(select(runtime("3.6.9"))).isEqualTo(ImageSelection.selected(LEGACY));
    }

    @Test
    void python27AndPython34GetTheLegacyImage() {
        assertThat(select(runtime("2.7.13", "3.4.2"))).isEqualTo(ImageSelection.selected(LEGACY));
    }

    @Test
    void firstFittingVariantWins() {
        assertThat(select(runtime("3.8.10", "3.11.2"))).isEqualTo(ImageSelection.selected(DEFAULT));
    }

    @Test
    void boundariesAreExact() {
        assertThat(select(runtime("3.9.0")).image()).isEqualTo(DEFAULT);
        assertThat(select(runtime("3.8.20")).image()).isEqualTo(LEGACY);
    }

    @Test
    void python35OnlyIsIncompatibleWithAReason() {
        var target = runtime("3.5.3");
        var selection = select(target);
        assertThat(selection.status()).isEqualTo(ImageSelection.Status.INCOMPATIBLE);
        assertThat(selection.image()).isNull();
        assertThat(selection.isRunnable()).isFalse();
        assertThat(selection.message()).contains("python >=3.9", "python 2.7 | >=3.6,<3.9", "python 3.5.3",
                target.resourceId().toString());
    }

    @Test
    void noPythonAtAllIsIncompatible() {
        assertThat(select(runtime()).status()).isEqualTo(ImageSelection.Status.INCOMPATIBLE);
    }

    @Test
    void clusterNeedsOneImageForAllMembers() {
        assertThat(select(runtime("3.11.2"), runtime("3.12.3")).image()).isEqualTo(DEFAULT);
        assertThat(select(runtime("3.11.2"), runtime("3.6.9")).status()).isEqualTo(ImageSelection.Status.INCOMPATIBLE);
        assertThat(select(runtime("3.11.2", "3.7.3"), runtime("3.6.9")).image()).isEqualTo(LEGACY);
    }

    @Test
    void notProfiledTargetBlocks() {
        var missing = UUID.randomUUID();
        var selection = ImageSelector.select(DEFAULT, VARIANTS, List.of(runtime("3.13.1")), List.of(missing));
        assertThat(selection.status()).isEqualTo(ImageSelection.Status.NOT_PROFILED);
        assertThat(selection.message()).contains(missing.toString(), "not profiled");
    }

    @Test
    void withoutVariantsTheActionImageIsUsedEvenIfNotProfiled() {
        var selection = ImageSelector.select(DEFAULT, List.of(), List.of(), List.of(UUID.randomUUID()));
        assertThat(selection).isEqualTo(ImageSelection.unconstrained(DEFAULT));
        assertThat(ImageSelector.select(null, null, List.of(), List.of())).isEqualTo(ImageSelection.unconstrained(null));
    }

    @Test
    void withoutTargetsTheActionImageIsUsed() {
        assertThat(ImageSelector.select(DEFAULT, VARIANTS, List.of(), List.of()))
                .isEqualTo(ImageSelection.unconstrained(DEFAULT));
    }

    @Test
    void variantWithoutRequirementsFitsEveryProfiledTarget() {
        var variants = List.of(new ImageVariant(LEGACY, Map.of("python", List.of("2.7"))),
                new ImageVariant(DEFAULT, Map.of()));
        assertThat(ImageSelector.select(null, variants, List.of(runtime("3.13.1")), List.of()).image())
                .isEqualTo(DEFAULT);
    }

    @Nested
    class OtherFacts {

        @Test
        void exactValuesIgnoreCase() {
            var variants = List.of(new ImageVariant(DEFAULT, Map.of("architecture", List.of("x86_64", "AARCH64"))));
            assertThat(ImageSelector.select(null, variants, List.of(runtime("3.11.2")), List.of()).image())
                    .isEqualTo(DEFAULT);
        }

        @Test
        void versionsOfOtherFacts() {
            var variants = List.of(new ImageVariant(DEFAULT, Map.of("systemd_version", List.of(">=232"),
                    "init_system", List.of("systemd"))));
            assertThat(ImageSelector.select(null, variants, List.of(runtime("3.11.2")), List.of()).image())
                    .isEqualTo(DEFAULT);
        }

        @Test
        void missingFactIsNotMet() {
            var target = new TargetRuntime(UUID.randomUUID(), List.of(), null, null, null, null, null, null, null);
            var variants = List.of(new ImageVariant(DEFAULT, Map.of("os_id", List.of("debian"))));
            assertThat(ImageSelector.select(null, variants, List.of(target), List.of()).status())
                    .isEqualTo(ImageSelection.Status.INCOMPATIBLE);
        }

        @Test
        void notEqual() {
            var variants = List.of(new ImageVariant(DEFAULT, Map.of("os_id", List.of("!=raspbian"))));
            assertThat(ImageSelector.select(null, variants, List.of(runtime("3.11.2")), List.of()).image())
                    .isEqualTo(DEFAULT);
        }
    }

    @Nested
    class Validate {

        @Test
        void acceptsTheShippedVariants() {
            ImageSelector.validate(VARIANTS);
            ImageSelector.validate(null);
            ImageSelector.validate(List.of());
        }

        @Test
        void rejectsMissingImage() {
            assertThatThrownBy(() -> ImageSelector.validate(List.of(new ImageVariant(" ", Map.of()))))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("'image'");
        }

        @Test
        void rejectsUnknownKey() {
            assertThatThrownBy(() -> ImageSelector.validate(List.of(new ImageVariant(DEFAULT,
                    Map.of("ram", List.of(">=1"))))))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("unknown requirement 'ram'");
        }

        @Test
        void rejectsInvalidRequirement() {
            assertThatThrownBy(() -> ImageSelector.validate(List.of(new ImageVariant(DEFAULT,
                    Map.of("python", List.of(">=three")))))).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> ImageSelector.validate(List.of(new ImageVariant(DEFAULT,
                    Map.of("python", List.of(" ")))))).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> ImageSelector.validate(List.of(new ImageVariant(DEFAULT,
                    Map.of("python", List.of()))))).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void placeholderInImageIsReplaced() {
        var variant = new ImageVariant("ghcr.io/x/ee:${capability.version}", Map.of("python", List.of("2.7")));
        assertThat(variant.replaceInImage("${capability.version}", "1.0.0").image()).isEqualTo("ghcr.io/x/ee:1.0.0");
        assertThat(variant.replaceInImage("${other}", "1.0.0")).isSameAs(variant);
    }
}
