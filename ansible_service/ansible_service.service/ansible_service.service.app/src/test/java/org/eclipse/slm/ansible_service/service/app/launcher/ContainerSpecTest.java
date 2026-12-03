package org.eclipse.slm.ansible_service.service.app.launcher;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ContainerSpecTest {

    private static ContainerSpec spec(String image, List<String> command, Map<String, String> env,
                                      Double cpus, Long memoryMb, Duration timeout) {
        return new ContainerSpec(image, command, env, "bridge", cpus, memoryMb, 1000, 0, timeout);
    }

    @Test
    void copiesCollectionsDefensively() {
        var command = new ArrayList<>(List.of("ansible-runner", "run"));
        var env = new HashMap<>(Map.of("HOME", "/runner/home"));

        var spec = spec("img:1", command, env, 1.0, 512L, Duration.ofMinutes(5));
        command.add("mutated");
        env.put("X", "Y");

        assertThat(spec.command()).containsExactly("ansible-runner", "run");
        assertThat(spec.env()).containsOnlyKeys("HOME");
        assertThatThrownBy(() -> spec.command().add("x")).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void nullEnvBecomesEmpty() {
        assertThat(spec("img:1", List.of("a"), null, 1.0, 512L, Duration.ofMinutes(5)).env()).isEmpty();
    }

    @Test
    void requiresImageCommandAndTimeout() {
        assertThatThrownBy(() -> spec(null, List.of("a"), Map.of(), 1.0, 512L, Duration.ofMinutes(5)))
                .isInstanceOf(NullPointerException.class).hasMessageContaining("image");
        assertThatThrownBy(() -> spec("img:1", null, Map.of(), 1.0, 512L, Duration.ofMinutes(5)))
                .isInstanceOf(NullPointerException.class).hasMessageContaining("command");
        assertThatThrownBy(() -> spec("img:1", List.of("a"), Map.of(), 1.0, 512L, null))
                .isInstanceOf(NullPointerException.class).hasMessageContaining("timeout");
    }

    @Test
    void timeoutMustBePositive() {
        assertThatThrownBy(() -> spec("img:1", List.of("a"), Map.of(), 1.0, 512L, Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("timeout");
        assertThatThrownBy(() -> spec("img:1", List.of("a"), Map.of(), 1.0, 512L, Duration.ofSeconds(-1)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("timeout");
    }

    @Test
    void cpusMustBePresentAndPositive() {
        assertThatThrownBy(() -> spec("img:1", List.of("a"), Map.of(), null, 512L, Duration.ofMinutes(5)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("cpus");
        assertThatThrownBy(() -> spec("img:1", List.of("a"), Map.of(), 0.0, 512L, Duration.ofMinutes(5)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("cpus");
        assertThatThrownBy(() -> spec("img:1", List.of("a"), Map.of(), Double.NaN, 512L, Duration.ofMinutes(5)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("cpus");
    }

    @Test
    void memoryMustBePresentAndPositive() {
        assertThatThrownBy(() -> spec("img:1", List.of("a"), Map.of(), 1.0, null, Duration.ofMinutes(5)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("memoryMb");
        assertThatThrownBy(() -> spec("img:1", List.of("a"), Map.of(), 1.0, 0L, Duration.ofMinutes(5)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("memoryMb");
    }
}
