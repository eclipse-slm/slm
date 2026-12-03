package org.eclipse.slm.ansible_service.api;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class PlaybookContractTest {

    @Test
    void versionIsMajorDotMinor() {
        assertThat(PlaybookContract.VERSION).isEqualTo(PlaybookContract.MAJOR + "." + PlaybookContract.MINOR);
        assertThat(PlaybookContract.VERSION).isEqualTo("1.0");
    }

    @Test
    void parsesValidVersions() {
        assertThat(PlaybookContract.parse("1.0")).contains(new PlaybookContract.Version(1, 0));
        assertThat(PlaybookContract.parse(" 2.13 ")).contains(new PlaybookContract.Version(2, 13));
        assertThat(PlaybookContract.parse("1.0").orElseThrow()).hasToString("1.0");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "1", "1.", ".1", "1.0.0", "v1.0", "01.0", "1.01", "a.b", "1,0", "-1.0", "1.0-rc1"})
    void rejectsInvalidVersions(String value) {
        assertThat(PlaybookContract.parse(value)).isEmpty();
    }

    @Test
    void rejectsNull() {
        assertThat(PlaybookContract.parse(null)).isEmpty();
        assertThat(PlaybookContract.isSupported(null)).isFalse();
    }

    @Test
    void compatibleIffSameMajorAndMinorNotGreater() {
        var service = new PlaybookContract.Version(1, 2);
        assertThat(PlaybookContract.isCompatible(new PlaybookContract.Version(1, 0), service)).isTrue();
        assertThat(PlaybookContract.isCompatible(new PlaybookContract.Version(1, 2), service)).isTrue();
        assertThat(PlaybookContract.isCompatible(new PlaybookContract.Version(1, 3), service)).isFalse();
        assertThat(PlaybookContract.isCompatible(new PlaybookContract.Version(0, 9), service)).isFalse();
        assertThat(PlaybookContract.isCompatible(new PlaybookContract.Version(2, 0), service)).isFalse();
    }

    @Test
    void supportsTheCurrentContractOnly() {
        assertThat(PlaybookContract.isSupported("1.0")).isTrue();
        assertThat(PlaybookContract.isSupported("1.1")).isFalse();
        assertThat(PlaybookContract.isSupported("2.0")).isFalse();
        assertThat(PlaybookContract.isSupported("garbage")).isFalse();
    }
}
