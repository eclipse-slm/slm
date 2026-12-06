package org.eclipse.slm.resource_management.common.aas;

import org.eclipse.slm.resource_management.common.resources.ResourceJpaRepository;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ResourceHostTrustTest {

    private final ResourceJpaRepository repository = mock(ResourceJpaRepository.class);
    private Instant now = Instant.parse("2026-12-06T08:00:00Z");
    private final ResourceHostTrust trust = new ResourceHostTrust(repository, Set.of(48048),
            Duration.ofSeconds(30), new Clock() {
                @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
                @Override public Clock withZone(java.time.ZoneId zone) { return this; }
                @Override public Instant instant() { return now; }
            });

    @Test
    void trustsTheSelfDescriptionPortOfAKnownResource() {
        when(repository.existsByIpOrHostnameIgnoreCase("10.0.0.5", "10.0.0.5")).thenReturn(true);
        when(repository.existsByIpOrHostnameIgnoreCase("Device-1", "Device-1")).thenReturn(true);

        assertThat(trust.test(URI.create("https://10.0.0.5:48048/submodels/abc"))).isTrue();
        assertThat(trust.test(URI.create("https://Device-1:48048/submodels/abc"))).isTrue();
        assertThat(trust.test(URI.create("https://10.0.0.5:443/submodels/abc"))).isFalse();
        assertThat(trust.test(URI.create("https://10.0.0.5/submodels/abc"))).isFalse();
    }

    @Test
    void doesNotTrustHostsThatAreNoResource() {
        assertThat(trust.test(URI.create("https://evil.example:48048/submodels/abc"))).isFalse();
        assertThat(trust.test(URI.create("not-absolute"))).isFalse();
    }

    @Test
    void comparesIpv6AddressesWithoutBrackets() {
        when(repository.existsByIpOrHostnameIgnoreCase("fd00::5", "fd00::5")).thenReturn(true);

        assertThat(trust.test(URI.create("https://[fd00::5]:48048/submodels/abc"))).isTrue();
    }

    @Test
    void asksTheDatabaseOncePerHostAndTimeToLive() {
        when(repository.existsByIpOrHostnameIgnoreCase(anyString(), anyString())).thenReturn(false, true);
        var url = URI.create("https://10.0.0.6:48048/submodels/abc");

        assertThat(trust.test(url)).isFalse();
        assertThat(trust.test(url)).isFalse();
        verify(repository, times(1)).existsByIpOrHostnameIgnoreCase("10.0.0.6", "10.0.0.6");

        now = now.plusSeconds(31);
        assertThat(trust.test(url)).isTrue();
        verify(repository, times(2)).existsByIpOrHostnameIgnoreCase("10.0.0.6", "10.0.0.6");
    }
}
