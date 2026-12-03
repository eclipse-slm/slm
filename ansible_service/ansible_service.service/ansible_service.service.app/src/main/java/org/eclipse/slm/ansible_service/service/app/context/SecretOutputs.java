package org.eclipse.slm.ansible_service.service.app.context;

import org.eclipse.slm.ansible_service.api.model.AnsibleJobErrorCode;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Validates the {@code secretOutputPath} of a job and creates the writer for the secrets a playbook returns under
 * {@code slm_secret_outputs}.
 *
 * <p>A path is {@code <engine>/<path>}: relative, at least two segments, only {@code [A-Za-z0-9._-]} segments (no
 * {@code .} or {@code ..}), and under one of the allowed prefixes ({@code ansible-service.security.secret-output-prefixes},
 * fail closed: none by default). The {@code credentials} engine is always blocked.
 */
public final class SecretOutputs {

    public static final int MAX_PATH_LENGTH = 255;
    private static final Pattern SEGMENT = Pattern.compile("[A-Za-z0-9._-]+");

    /** Vault location the secrets are written to. */
    public record Target(String engine, String path) {
        /** Only the location, never secret values. */
        @Override
        public String toString() {
            return this.engine + "/" + this.path;
        }
    }

    private final List<String> prefixes;

    /** @param prefixes allowed locations ({@code <engine>} or {@code <engine>/<prefix>}); empty: none allowed */
    public SecretOutputs(Collection<String> prefixes) {
        var normalized = new ArrayList<String>();
        for (var prefix : prefixes) {
            var p = prefix.strip().replaceAll("^/+|/+$", "").toLowerCase(Locale.ROOT);
            if (!p.isEmpty()) {
                normalized.add(p);
            }
        }
        this.prefixes = List.copyOf(normalized);
    }

    /**
     * @return the target, or {@code null} if {@code secretOutputPath} is null or blank
     * @throws JobPreparationException {@link AnsibleJobErrorCode#INVALID_REQUEST} for a malformed path,
     *                                 {@link AnsibleJobErrorCode#SECRET_ACCESS_DENIED} for the {@code credentials}
     *                                 engine or a path outside the allowed prefixes
     */
    public Target parse(String secretOutputPath) {
        if (secretOutputPath == null || secretOutputPath.isBlank()) {
            return null;
        }
        if (secretOutputPath.length() > MAX_PATH_LENGTH) {
            throw invalid("secretOutputPath must not be longer than " + MAX_PATH_LENGTH + " characters");
        }
        var segments = secretOutputPath.split("/", -1);
        if (segments.length < 2) {
            throw invalid("secretOutputPath must have the form <engine>/<path>");
        }
        for (var segment : segments) {
            if (segment.isEmpty() || segment.equals(".") || segment.equals("..") || !SEGMENT.matcher(segment).matches()) {
                throw invalid("secretOutputPath must be a relative path of plain segments without '.', '..' or empty segments");
            }
        }
        var engine = segments[0];
        if (JobContextResolver.BLOCKED_SECRET_ENGINES.contains(engine.toLowerCase(Locale.ROOT))) {
            throw denied();
        }
        var normalized = secretOutputPath.toLowerCase(Locale.ROOT);
        var allowed = this.prefixes.stream().anyMatch(p -> normalized.equals(p) || normalized.startsWith(p + "/"));
        if (!allowed) {
            throw denied();
        }
        return new Target(engine, secretOutputPath.substring(engine.length() + 1));
    }

    /**
     * Writer for the target. The vault access must be authenticated for the job (see
     * {@link VaultSecretReader#ensureAuthenticated()}).
     */
    public Writer writer(Target target, VaultSecretReader vault) {
        return new Writer(target, vault);
    }

    private static JobPreparationException invalid(String message) {
        return new JobPreparationException(AnsibleJobErrorCode.INVALID_REQUEST, message);
    }

    private static JobPreparationException denied() {
        return new JobPreparationException(AnsibleJobErrorCode.SECRET_ACCESS_DENIED,
                "secretOutputPath is not under an allowed location");
    }

    /** Writes the secret outputs of one job to Vault with the job's identity. */
    public static final class Writer {
        private final Target target;
        private final VaultSecretReader vault;

        private Writer(Target target, VaultSecretReader vault) {
            this.target = target;
            this.vault = vault;
        }

        public Target target() {
            return this.target;
        }

        /**
         * @throws JobPreparationException {@link AnsibleJobErrorCode#SECRET_ACCESS_DENIED} if Vault denied the write,
         *                                 otherwise {@link AnsibleJobErrorCode#DEPENDENCY_UNAVAILABLE}; the message
         *                                 holds no secret (only status / exception class)
         */
        public void write(Map<String, String> values) {
            try {
                this.vault.putKv(this.target.engine(), this.target.path(), values);
            } catch (RuntimeException e) {
                // only an explicit HTTP 4xx from Vault is a denial; everything else (5xx, I/O, unknown) is unavailability
                var status = PreparationErrors.httpStatus(e);
                var code = status.isPresent() && status.getAsInt() >= 400 && status.getAsInt() < 500
                        ? AnsibleJobErrorCode.SECRET_ACCESS_DENIED : AnsibleJobErrorCode.DEPENDENCY_UNAVAILABLE;
                throw new JobPreparationException(code,
                        "Writing the secret outputs to Vault failed (" + PreparationErrors.describe(e) + ")");
            }
        }

        /** Logs in to Vault now (the job's token may expire while the job runs). */
        public void authenticate() {
            try {
                this.vault.ensureAuthenticated();
            } catch (RuntimeException e) {
                throw new JobPreparationException(PreparationErrors.classifySecretAccess(e),
                        "Access to the secret output location failed (" + PreparationErrors.describe(e) + ")");
            }
        }

        @Override
        public String toString() {
            return "SecretOutputs.Writer[" + this.target + "]";
        }
    }
}
