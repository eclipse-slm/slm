package org.eclipse.slm.resource_management.common.aas.submodels.aid;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class InterfaceRevisionsTest {

    @Test
    void theRevisionChangesWithTheInterfacesOfTheResourceAndWithARestart() {
        var revisions = new InterfaceRevisions();
        var changed = UUID.randomUUID();
        var other = UUID.randomUUID();
        var before = revisions.of(changed);
        var otherBefore = revisions.of(other);
        assertThat(revisions.of(changed)).isEqualTo(before);

        revisions.onProvidedServicesChanged(new ProvidedServicesChangedEvent(changed));
        var after = revisions.of(changed);
        assertThat(after).isNotEqualTo(before);
        assertThat(revisions.of(other)).isEqualTo(otherBefore);
        revisions.onProvidedServicesChanged(new ProvidedServicesChangedEvent(changed));
        assertThat(revisions.of(changed)).isNotIn(before, after);

        assertThat(new InterfaceRevisions().of(other)).isNotEqualTo(otherBefore);
    }
}
