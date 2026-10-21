package org.eclipse.slm.ansible_service.service.app.jobs;

import com.fasterxml.jackson.core.io.JsonStringEncoder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Replaces known secret values in log output, events and artifact data.
 * <p>
 * For every secret the masker also registers derived forms that typically show up in Ansible output:
 * <ul>
 *     <li>the form with {@code \r\n} normalised to {@code \n},</li>
 *     <li>for multi-line secrets (e.g. private keys) each single line, except PEM header/footer lines
 *     ({@code -----BEGIN ...-----} / {@code -----END ...-----}), so that line-by-line logs are masked,</li>
 *     <li>the JSON-escaped form (without surrounding quotes), also with non-ASCII as {@code \}{@code uXXXX}
 *     as Python's {@code json.dumps} writes it,</li>
 *     <li>the URL-encoded (UTF-8) form, with {@code +} and with {@code %20} for spaces.</li>
 * </ul>
 * All occurrences of all registered values are located (including overlapping ones), their intervals are merged
 * and each merged interval is replaced by a single {@link #MASK}, so overlapping secrets never leak partially.
 * <p>
 * <b>Limitation:</b> values (and derived lines) shorter than {@value #MIN_SECRET_LENGTH} characters after trimming
 * are <b>not</b> masked, because masking them would destroy unrelated output. The constructor logs a WARN with the
 * number of skipped non-blank secrets (never their values).
 */
public class SecretMasker {

    private static final Logger LOG = LoggerFactory.getLogger(SecretMasker.class);

    static final String MASK = "********";
    static final int MIN_SECRET_LENGTH = 4;

    /** All variants registered so far; guarded by {@code this}. */
    private final Set<String> variants = new LinkedHashSet<>();
    /** Sorted snapshot of {@link #variants} (longest first), replaced on {@link #addSecrets}. */
    private volatile List<String> secrets = List.of();

    public SecretMasker(Collection<String> secrets) {
        addSecrets(secrets);
    }

    /**
     * Registers further secret values (e.g. outputs a playbook returns while the job runs). Applies to all later
     * {@link #mask} calls; thread-safe.
     */
    public synchronized void addSecrets(Collection<String> secrets) {
        var skipped = 0;
        for (var secret : secrets) {
            if (secret == null || secret.isBlank()) {
                continue;
            }
            if (!isMaskable(secret)) {
                skipped++;
                continue;
            }
            addWithEncodings(this.variants, secret);
            var normalised = secret.replace("\r\n", "\n");
            addWithEncodings(this.variants, normalised);
            if (normalised.indexOf('\n') >= 0) {
                for (var line : normalised.split("\n")) {
                    var trimmed = line.strip();
                    if (isMaskable(trimmed) && !isPemBoundary(trimmed)) {
                        addWithEncodings(this.variants, trimmed);
                    }
                }
            }
        }
        if (skipped > 0) {
            LOG.warn("{} secret value(s) shorter than {} characters will not be masked in job output",
                    skipped, MIN_SECRET_LENGTH);
        }
        this.secrets = this.variants.stream()
                .filter(SecretMasker::isMaskable)
                .sorted(Comparator.comparingInt(String::length).reversed())
                .toList();
    }

    public static SecretMasker none() {
        return new SecretMasker(List.of());
    }

    private static boolean isMaskable(String value) {
        return value.strip().length() >= MIN_SECRET_LENGTH;
    }

    private static boolean isPemBoundary(String line) {
        return line.startsWith("-----") && line.endsWith("-----")
                && (line.startsWith("-----BEGIN ") || line.startsWith("-----END "));
    }

    private static void addWithEncodings(Set<String> target, String value) {
        target.add(value);
        var json = new String(JsonStringEncoder.getInstance().quoteAsString(value));
        target.add(json);
        target.add(asciiOnly(json));
        var url = URLEncoder.encode(value, StandardCharsets.UTF_8);
        target.add(url);
        target.add(url.replace("+", "%20"));
    }

    private static String asciiOnly(String value) {
        var sb = new StringBuilder(value.length());
        for (var i = 0; i < value.length(); i++) {
            var c = value.charAt(i);
            if (c < 0x80) {
                sb.append(c);
            } else {
                sb.append(String.format("\\u%04x", (int) c));
            }
        }
        return sb.toString();
    }

    public String mask(String text) {
        var secrets = this.secrets;
        if (text == null || secrets.isEmpty() || text.isEmpty()) {
            return text;
        }
        // mark every character covered by any occurrence of any secret
        BitSet covered = null;
        for (var secret : secrets) {
            var from = text.indexOf(secret);
            while (from >= 0) {
                if (covered == null) {
                    covered = new BitSet(text.length());
                }
                covered.set(from, from + secret.length());
                from = text.indexOf(secret, from + 1);
            }
        }
        if (covered == null) {
            return text;
        }
        var result = new StringBuilder(text.length());
        var pos = 0;
        while (pos < text.length()) {
            var start = covered.nextSetBit(pos);
            if (start < 0) {
                result.append(text, pos, text.length());
                break;
            }
            var end = covered.nextClearBit(start);
            result.append(text, pos, start).append(MASK);
            pos = end;
        }
        return result.toString();
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> maskMap(Map<String, Object> map) {
        if (map == null) {
            return null;
        }
        var result = new LinkedHashMap<String, Object>();
        map.forEach((k, v) -> result.put(k, maskValue(v)));
        return result;
    }

    @SuppressWarnings("unchecked")
    private Object maskValue(Object value) {
        if (value instanceof String s) {
            return mask(s);
        }
        if (value instanceof Map<?, ?> m) {
            return maskMap((Map<String, Object>) m);
        }
        if (value instanceof List<?> l) {
            return l.stream().map(this::maskValue).toList();
        }
        return value;
    }
}
