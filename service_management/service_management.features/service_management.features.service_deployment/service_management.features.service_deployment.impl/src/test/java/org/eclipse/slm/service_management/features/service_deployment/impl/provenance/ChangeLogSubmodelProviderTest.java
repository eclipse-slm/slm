package org.eclipse.slm.service_management.features.service_deployment.impl.provenance;

import org.eclipse.digitaltwin.aas4j.v3.model.Property;
import org.eclipse.slm.aas.core.version.ApiVersion;
import org.eclipse.slm.aas.server.core.provider.RequestContext;
import org.eclipse.slm.service_management.features.service_deployment.api.provenance.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ChangeLogSubmodelProviderTest {

    private final ChangeLogService changeLog = mock(ChangeLogService.class);
    private final InstanceProvenanceService provenance = mock(InstanceProvenanceService.class);
    private final ChangeLogProperties properties = new ChangeLogProperties();
    private final RequestContext ctx = RequestContext.of(ApiVersion.V3_0);
    private final UUID id = UUID.randomUUID();
    private final long[] now = {0};
    private ChangeLogSubmodelProvider provider;
    private long count = 3;
    private String head = "h3";

    private static StoredChangeLogEntry stored(long sequence) {
        return new StoredChangeLogEntry(sequence, Instant.now(), "h" + sequence, null,
                new ChangeLogEntry(UUID.randomUUID(), Instant.now(), "X", null, null, null, null, null, List.of(), List.of(),
                        null, null, null, null, null, Map.of()), "SLM");
    }

    @BeforeEach
    void setUp() {
        var clock = new Clock() {
            public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
            public Clock withZone(java.time.ZoneId z) { return this; }
            public Instant instant() { return Instant.ofEpochSecond(now[0]); }
        };
        provider = new ChangeLogSubmodelProvider(changeLog, provenance, properties, clock);
        when(provenance.canRead(eq(id), any())).thenReturn(true);
        when(provenance.find(id)).thenReturn(java.util.Optional.empty());
        when(changeLog.count(id)).thenAnswer(i -> count);
        when(changeLog.getLatest(eq(id), any(), anyInt())).thenAnswer(i -> List.of(stored(Long.parseLong(head.substring(1)))));
        when(changeLog.verify(id)).thenReturn(true);
    }

    private String chainValid() {
        var submodel = provider.getSubmodel(ChangeLogSubmodel.SUBMODEL_ID_PREFIX + id, ctx).orElseThrow();
        return submodel.getSubmodelElements().stream().filter(e -> "ChainValid".equals(e.getIdShort()))
                .map(e -> ((Property) e).getValue()).findFirst().orElseThrow();
    }

    @Test
    void anUnchangedLogIsVerifiedOnlyOncePerCachePeriod() {
        assertThat(chainValid()).isEqualTo("true");
        assertThat(chainValid()).isEqualTo("true");
        verify(changeLog, times(1)).verify(id);

        now[0] += Duration.ofMinutes(2).toSeconds();
        chainValid();
        verify(changeLog, times(2)).verify(id);
    }

    @Test
    void aNewEntryOrChangedHeadForcesANewVerification() {
        chainValid();
        count = 4; head = "h4";
        chainValid();
        verify(changeLog, times(2)).verify(id);
    }

    @Test
    void aBrokenChainIsNeverCached() {
        when(changeLog.verify(id)).thenReturn(false);
        assertThat(chainValid()).isEqualTo("false");
        assertThat(chainValid()).isEqualTo("false");
        verify(changeLog, times(2)).verify(id);
    }

    @Test
    void zeroDisablesTheCache() {
        properties.setChainValidCache(Duration.ZERO);
        chainValid();
        chainValid();
        verify(changeLog, times(2)).verify(id);
    }

    @Test
    void unreadableInstanceHasNoSubmodel() {
        when(provenance.canRead(eq(id), any())).thenReturn(false);
        assertThat(provider.getSubmodel(ChangeLogSubmodel.SUBMODEL_ID_PREFIX + id, ctx)).isEmpty();
    }
}
