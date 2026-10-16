package org.eclipse.slm.ansible_service.service.app.workspace;

import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.util.HashMap;

import static org.assertj.core.api.Assertions.assertThat;

class TarWriterTest {

    @Test
    void writesEntriesUnderRunnerWithModeAndOwner() throws Exception {
        var bundle = new WorkspaceBundle().directory("env", 0700).file("env/extravars", "{}", 0600);

        var tar = TarWriter.toTar(bundle, 1000, 0);

        var modes = new HashMap<String, Integer>();
        try (var in = new TarArchiveInputStream(new ByteArrayInputStream(tar))) {
            for (var e = in.getNextEntry(); e != null; e = in.getNextEntry()) {
                modes.put(e.getName(), e.getMode() & 07777);
                assertThat(e.getLongUserId()).isEqualTo(1000);
                assertThat(e.getLongGroupId()).isEqualTo(0);
            }
        }
        assertThat(modes).containsEntry("runner/", 0755).containsEntry("runner/env/", 0700)
                .containsEntry("runner/env/extravars", 0600);
    }
}
