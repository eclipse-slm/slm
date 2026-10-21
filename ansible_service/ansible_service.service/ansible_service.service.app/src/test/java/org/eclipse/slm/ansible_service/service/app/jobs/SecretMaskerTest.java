package org.eclipse.slm.ansible_service.service.app.jobs;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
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

    private static final String KEY = """
            -----BEGIN OPENSSH PRIVATE KEY-----
            b3BlbnNzaC1rZXktdjEAAAAABG5vbmUAAAAEbm9uZQAAAAAAAAABAAAAMwAAAAtzc2gtZW
            QyNTUxOQAAACBzZWNyZXRrZXltYXRlcmlhbHNlY3JldGtleW1hdGVyaWFsAAAAkA==
            -----END OPENSSH PRIVATE KEY-----
            """;

    @Test
    void masksEachLineOfMultiLineSecretWhenLoggedLineByLine() {
        var masker = new SecretMasker(List.of(KEY));

        for (var line : KEY.split("\n")) {
            var masked = masker.mask(line);
            if (line.startsWith("-----")) {
                assertThat(masked).isEqualTo(line);
            } else {
                assertThat(masked).isEqualTo(SecretMasker.MASK);
            }
        }
        assertThat(masker.mask("key: " + KEY)).doesNotContain("b3BlbnNzaC1").doesNotContain("QyNTUxOQ");
    }

    @Test
    void masksCrlfVariantOfMultiLineSecret() {
        var crlfKey = KEY.replace("\n", "\r\n");
        var masker = new SecretMasker(List.of(crlfKey));

        assertThat(masker.mask(KEY)).doesNotContain("b3BlbnNzaC1").doesNotContain("QyNTUxOQ");
        assertThat(masker.mask("QyNTUxOQAAACBzZWNyZXRrZXltYXRlcmlhbHNlY3JldGtleW1hdGVyaWFsAAAAkA==\r"))
                .isEqualTo(SecretMasker.MASK + "\r");
    }

    @Test
    void masksJsonEscapedForm() throws Exception {
        var secret = "pa\"ss\\word\nnext";
        var json = new ObjectMapper().writeValueAsString(Map.of("stdout", "value=" + secret));
        var masker = new SecretMasker(List.of(secret));

        var masked = masker.mask(json);

        assertThat(masked).doesNotContain("pa\\\"ss").doesNotContain("word\\nnext").contains(SecretMasker.MASK);
    }

    @Test
    void masksJsonEscapedPrivateKeyInEventStdout() throws Exception {
        var json = new ObjectMapper().writeValueAsString(Map.of("msg", KEY));
        var masker = new SecretMasker(List.of(KEY));

        assertThat(masker.mask(json)).doesNotContain("b3BlbnNzaC1").doesNotContain("QyNTUxOQ");
    }

    @Test
    void masksUrlEncodedForm() {
        var secret = "p@ss w/rd&x";
        var encoded = URLEncoder.encode(secret, StandardCharsets.UTF_8);
        var masker = new SecretMasker(List.of(secret));

        assertThat(masker.mask("https://u:" + encoded + "@host/")).isEqualTo("https://u:" + SecretMasker.MASK + "@host/");
        assertThat(masker.mask("https://u:" + encoded.replace("+", "%20") + "@host/"))
                .isEqualTo("https://u:" + SecretMasker.MASK + "@host/");
    }

    @Test
    void overlappingSecretsDoNotLeakPartially() {
        var masker = new SecretMasker(List.of("abcdef", "defghi"));

        var masked = masker.mask("xxabcdefghixx");

        assertThat(masked).isEqualTo("xx" + SecretMasker.MASK + "xx");
        assertThat(masker.mask("defghi abcdef")).isEqualTo(SecretMasker.MASK + " " + SecretMasker.MASK);
    }

    @Test
    void overlappingOccurrencesOfSameSecretAreMasked() {
        var masker = new SecretMasker(List.of("abab"));

        assertThat(masker.mask("xabababx")).isEqualTo("x" + SecretMasker.MASK + "x");
    }

    @Test
    void regexMetaCharactersInSecretsAreLiteral() {
        var masker = new SecretMasker(List.of("a.b*c(d)", "\\E[x]"));

        assertThat(masker.mask("a.b*c(d) axbbc \\E[x]")).isEqualTo(SecretMasker.MASK + " axbbc " + SecretMasker.MASK);
    }

    @Test
    void logsWarningWithCountOfSkippedShortSecretsWithoutValues() {
        var logger = (Logger) LoggerFactory.getLogger(SecretMasker.class);
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        try {
            new SecretMasker(Arrays.asList("abc", "xy", null, "", "longenough"));
        } finally {
            logger.detachAppender(appender);
        }

        assertThat(appender.list).hasSize(1);
        var event = appender.list.get(0);
        assertThat(event.getLevel()).isEqualTo(Level.WARN);
        assertThat(event.getFormattedMessage()).contains("2").doesNotContain("abc").doesNotContain("xy");
    }

    @Test
    void noWarningWhenNothingSkipped() {
        var logger = (Logger) LoggerFactory.getLogger(SecretMasker.class);
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        try {
            new SecretMasker(Arrays.asList("longenough", null, ""));
        } finally {
            logger.detachAppender(appender);
        }

        assertThat(appender.list).isEmpty();
    }

    @Test
    void secretsAddedLaterAreMaskedFromThenOn() {
        var masker = new SecretMasker(List.of("first-secret"));
        assertThat(masker.mask("late-secret first-secret")).isEqualTo("late-secret ********");

        masker.addSecrets(List.of("late-secret"));

        assertThat(masker.mask("late-secret first-secret")).isEqualTo("******** ********");
    }
}
