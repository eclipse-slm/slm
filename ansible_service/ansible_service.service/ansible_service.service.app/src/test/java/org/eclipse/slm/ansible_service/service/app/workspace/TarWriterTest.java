package org.eclipse.slm.ansible_service.service.app.workspace;

import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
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

    @Test
    void supportsBigUidAndGid() throws Exception {
        var bundle = new WorkspaceBundle().file("a", "x", 0644);

        var tar = TarWriter.toTar(bundle, 1000680000, 1000680000);

        try (var in = new TarArchiveInputStream(new ByteArrayInputStream(tar))) {
            for (var e = in.getNextEntry(); e != null; e = in.getNextEntry()) {
                assertThat(e.getLongUserId()).isEqualTo(1000680000L);
                assertThat(e.getLongGroupId()).isEqualTo(1000680000L);
            }
        }
    }

    @Test
    void roundTripsLongNamesWithContent() throws Exception {
        var longDir = "project/" + "d".repeat(80);
        var longFile = longDir + "/" + "f".repeat(60) + ".yml";
        var bundle = new WorkspaceBundle().directory(longDir, 0555).file(longFile, "hello", 0444);

        var tar = TarWriter.toTar(bundle, 1000, 0);

        var contents = new HashMap<String, String>();
        var modes = new HashMap<String, Integer>();
        try (var in = new TarArchiveInputStream(new ByteArrayInputStream(tar))) {
            for (var e = in.getNextEntry(); e != null; e = in.getNextEntry()) {
                modes.put(e.getName(), e.getMode() & 07777);
                contents.put(e.getName(), new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        assertThat(("runner/" + longFile).length()).isGreaterThan(100);
        assertThat(contents).containsEntry("runner/" + longFile, "hello");
        assertThat(modes).containsEntry("runner/" + longDir + "/", 0555).containsEntry("runner/" + longFile, 0444);
    }

    @Test
    void masksModeToPermissionBits() throws Exception {
        var bundle = new WorkspaceBundle().file("a", "x", 040644).directory("d", 0100755);

        var tar = TarWriter.toTar(bundle, 1000, 0);

        try (var in = new TarArchiveInputStream(new ByteArrayInputStream(tar))) {
            for (var e = in.getNextEntry(); e != null; e = in.getNextEntry()) {
                if (e.getName().equals("runner/a")) {
                    assertThat(e.getMode()).isEqualTo(0100644);
                    assertThat(e.isFile()).isTrue();
                }
                if (e.getName().equals("runner/d/")) {
                    assertThat(e.getMode()).isEqualTo(040755);
                    assertThat(e.isDirectory()).isTrue();
                }
            }
        }
    }
}
