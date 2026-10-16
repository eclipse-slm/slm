package org.eclipse.slm.ansible_service.service.app.launcher;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Launcher-independent description of a job container.
 *
 * <p>{@code image}, {@code command} and {@code timeout} are required, {@code timeout} must be positive and
 * {@code cpus}/{@code memoryMb} must be present and positive. {@code command} and {@code env} are copied into
 * immutable collections; a {@code null} env becomes empty. {@code network} may be {@code null} (launcher default).
 */
public record ContainerSpec(
        String image,
        List<String> command,
        Map<String, String> env,
        String network,
        Double cpus,
        Long memoryMb,
        int uid,
        int gid,
        Duration timeout
) {
    public ContainerSpec {
        Objects.requireNonNull(image, "image");
        Objects.requireNonNull(command, "command");
        Objects.requireNonNull(timeout, "timeout");
        command = List.copyOf(command);
        env = env == null ? Map.of() : Map.copyOf(env);
        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("timeout must be positive but was " + timeout);
        }
        if (cpus == null || !(cpus > 0) || cpus.isInfinite()) {
            throw new IllegalArgumentException("cpus must be > 0 but was " + cpus);
        }
        if (memoryMb == null || memoryMb <= 0) {
            throw new IllegalArgumentException("memoryMb must be > 0 but was " + memoryMb);
        }
    }
}
