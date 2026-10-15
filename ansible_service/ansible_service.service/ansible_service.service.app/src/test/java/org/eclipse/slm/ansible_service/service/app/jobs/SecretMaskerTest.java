package org.eclipse.slm.ansible_service.service.app.jobs;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class SecretMaskerTest {

    @Test
    void masksAllKnownSecrets() {
        var masker = new SecretMasker(List.of("s3cret", "token-abc"));

        assertThat(masker.mask("pw=s3cret and token-abc!")).isEqualTo("pw=******** and ********!");
    }

    @Test
    void ignoresShortAndBlankValues() {
        var masker = new SecretMasker(List.of("", "ab", "  "));

        assertThat(masker.mask("ab cd")).isEqualTo("ab cd");
    }

    @Test
    void masksLongestFirst() {
        var masker = new SecretMasker(List.of("abcd", "abcdefgh"));

        assertThat(masker.mask("xabcdefghx")).isEqualTo("x********x");
    }

    @Test
    void masksNestedMapValues() {
        var masker = new SecretMasker(List.of("s3cret"));

        var masked = masker.maskMap(Map.of("a", "s3cret", "b", Map.of("c", "x s3cret"), "n", 5));

        assertThat(masked).containsEntry("a", "********").containsEntry("n", 5);
        assertThat((Map<String, Object>) masked.get("b")).containsEntry("c", "x ********");
    }

    @Test
    void nullSafe() {
        assertThat(new SecretMasker(List.of("s3cret")).mask(null)).isNull();
    }
}
