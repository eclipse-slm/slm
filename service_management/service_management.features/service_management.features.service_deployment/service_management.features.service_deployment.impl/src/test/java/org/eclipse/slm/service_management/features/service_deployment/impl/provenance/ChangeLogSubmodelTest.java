package org.eclipse.slm.service_management.features.service_deployment.impl.provenance;

import org.eclipse.digitaltwin.aas4j.v3.model.Property;
import org.eclipse.digitaltwin.aas4j.v3.model.SubmodelElementCollection;
import org.eclipse.slm.service_management.features.service_deployment.api.provenance.*;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class ChangeLogSubmodelTest {

    private static StoredChangeLogEntry stored(long sequence) {
        return new StoredChangeLogEntry(sequence, Instant.now(), "h" + sequence, sequence == 1 ? null : "h" + (sequence - 1),
                new ChangeLogEntry(UUID.randomUUID(), Instant.now(), "X", null, null, null, null, null, List.of(), List.of(),
                        null, null, null, null, null, Map.of("k", "v")), "SLM");
    }

    private static String prop(Object submodel, String idShort) {
        return ((org.eclipse.digitaltwin.aas4j.v3.model.Submodel) submodel).getSubmodelElements().stream()
                .filter(e -> e instanceof Property && idShort.equals(e.getIdShort())).findFirst()
                .map(e -> ((Property) e).getValue()).orElse(null);
    }

    @Test
    void showsOnlyTheGivenEntriesButCountsAllAndExposesTheHead() {
        var submodel = new ChangeLogSubmodel(UUID.randomUUID(), List.of(stored(99), stored(100)), 100, true, "DEPLOYED");
        assertThat(prop(submodel, "EntryCount")).isEqualTo("100");
        assertThat(prop(submodel, "EntriesShown")).isEqualTo("2");
        assertThat(prop(submodel, "HeadHash")).isEqualTo("h100");
        assertThat(prop(submodel, "ChainValid")).isEqualTo("true");
        var entries = (SubmodelElementCollection) submodel.getSubmodelElements().stream()
                .filter(e -> "Entries".equals(e.getIdShort())).findFirst().orElseThrow();
        assertThat(entries.getValue()).extracting(e -> e.getIdShort()).containsExactly("Entry_99", "Entry_100");
    }

    @Test
    void emptyLogHasNoHead() {
        var submodel = new ChangeLogSubmodel(UUID.randomUUID(), List.of(), 0, true, "UNKNOWN");
        assertThat(prop(submodel, "HeadHash")).isNull();
        assertThat(prop(submodel, "EntryCount")).isEqualTo("0");
    }
}
