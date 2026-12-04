package org.eclipse.slm.ansible_service.service.app.workspace;

import org.eclipse.slm.ansible_service.service.app.context.ResolvedJobContext;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class PrivateDataDirBuilderTest {

    @Test
    void assemblesProjectInventoryAndEnv() {
        var repo = new RepoFetcher.FetchedRepo("abc123", Map.of("install.yml", "- hosts: all\n".getBytes()));
        var ctx = new ResolvedJobContext(List.of(UUID.randomUUID()), null, null, Map.of(), List.of(), Map.of(), Map.of(), Map.of(),
                Map.of(), null, null);

        var bundle = new PrivateDataDirBuilder(new InventoryBuilder(), new ExtraVarsBuilder())
                .build(UUID.randomUUID(), ctx, repo);

        assertThat(bundle.entries()).containsKeys("project/install.yml", "inventory/hosts.yml", "env/extravars",
                "artifacts", "home", "project");
        assertThat(bundle.entries().get("project/install.yml").mode()).isEqualTo(0444);
        assertThat(bundle.entries().get("project").mode()).isEqualTo(0555);
        assertThat(bundle.entries().get("artifacts").directory()).isTrue();
    }

    @Test
    void nestedDirectoriesAndExecutableFiles() {
        var repo = new RepoFetcher.FetchedRepo("abc123",
                Map.of("install.yml", "x".getBytes(), "roles/x/tasks/main.yml", "y".getBytes(),
                        "scripts/run.sh", "#!/bin/sh\n".getBytes()),
                Set.of("scripts/run.sh"));
        var ctx = new ResolvedJobContext(List.of(UUID.randomUUID()), null, null, Map.of(), List.of(), Map.of(), Map.of(), Map.of(),
                Map.of(), null, null);

        var bundle = new PrivateDataDirBuilder(new InventoryBuilder(), new ExtraVarsBuilder())
                .build(UUID.randomUUID(), ctx, repo);

        for (var dir : List.of("project/roles", "project/roles/x", "project/roles/x/tasks", "project/scripts")) {
            assertThat(bundle.entries().get(dir).directory()).as(dir).isTrue();
            assertThat(bundle.entries().get(dir).mode()).as(dir).isEqualTo(0555);
        }
        assertThat(bundle.entries().get("project/roles/x/tasks/main.yml").mode()).isEqualTo(0444);
        assertThat(bundle.entries().get("project/install.yml").mode()).isEqualTo(0444);
        assertThat(bundle.entries().get("project/scripts/run.sh").mode()).isEqualTo(0555);
    }
}
