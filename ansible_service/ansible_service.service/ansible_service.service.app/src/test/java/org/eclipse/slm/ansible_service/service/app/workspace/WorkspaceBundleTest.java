package org.eclipse.slm.ansible_service.service.app.workspace;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkspaceBundleTest {

    @Test
    void storesFilesAndDirectories() {
        var bundle = new WorkspaceBundle().directory("env", 0700).file("env/extravars", "{}", 0600)
                .directory("project/roles/x", 0555);

        assertThat(bundle.text("env/extravars")).isEqualTo("{}");
        assertThat(bundle.entries().get("env").directory()).isTrue();
        assertThat(bundle.entries().get("env/extravars").mode()).isEqualTo(0600);
        assertThat(bundle.entries().keySet()).containsExactly("env", "env/extravars", "project/roles/x");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "/etc/passwd", "a\\b", "a//b", "a/", "../x", "a/../b", "./a", "a/./b", "..", ".", "a/\0b"})
    void rejectsUnsafeFilePaths(String path) {
        assertThatThrownBy(() -> new WorkspaceBundle().file(path, "x", 0600))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("path");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "/abs", "a\\b", "a//b", "..", "a/.."})
    void rejectsUnsafeDirectoryPaths(String path) {
        assertThatThrownBy(() -> new WorkspaceBundle().directory(path, 0755))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("path");
    }

    @Test
    void rejectsNullPath() {
        assertThatThrownBy(() -> new WorkspaceBundle().file(null, "x", 0600))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void allowsDotsInsideNames() {
        var bundle = new WorkspaceBundle().file("project/.hidden/..x/a.b.yml", "x", 0444);

        assertThat(bundle.text("project/.hidden/..x/a.b.yml")).isEqualTo("x");
    }

    @Test
    void rejectsDuplicatePaths() {
        var bundle = new WorkspaceBundle().file("a/b", "x", 0600);

        assertThatThrownBy(() -> bundle.file("a/b", "y", 0600)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("a/b");
        assertThatThrownBy(() -> bundle.directory("a/b", 0700)).isInstanceOf(IllegalStateException.class);
        assertThat(bundle.text("a/b")).isEqualTo("x");
    }
}
