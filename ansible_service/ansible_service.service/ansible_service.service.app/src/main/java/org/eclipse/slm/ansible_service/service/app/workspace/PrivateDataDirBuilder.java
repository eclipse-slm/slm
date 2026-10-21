package org.eclipse.slm.ansible_service.service.app.workspace;

import org.eclipse.slm.ansible_service.service.app.context.ResolvedJobContext;

import java.util.TreeSet;
import java.util.UUID;

/** Assembles the complete ansible-runner private data dir for one job. */
public class PrivateDataDirBuilder {

    private final InventoryBuilder inventoryBuilder;
    private final ExtraVarsBuilder extraVarsBuilder;

    public PrivateDataDirBuilder(InventoryBuilder inventoryBuilder, ExtraVarsBuilder extraVarsBuilder) {
        this.inventoryBuilder = inventoryBuilder;
        this.extraVarsBuilder = extraVarsBuilder;
    }

    public WorkspaceBundle build(UUID jobId, ResolvedJobContext context, RepoFetcher.FetchedRepo repo) {
        var bundle = new WorkspaceBundle();
        bundle.directory("project", 0555);
        var dirs = new TreeSet<String>();
        repo.files().keySet().forEach(path -> {
            var idx = path.lastIndexOf('/');
            while (idx > 0) {
                dirs.add(path.substring(0, idx));
                idx = path.lastIndexOf('/', idx - 1);
            }
        });
        dirs.forEach(d -> bundle.directory("project/" + d, 0555));
        repo.files().forEach((path, content) ->
                bundle.file("project/" + path, content, repo.executables().contains(path) ? 0555 : 0444));

        bundle.directory("inventory", 0755);
        bundle.directory("inventory/host_vars", 0700);
        bundle.directory("ssh", 0700);
        bundle.directory("env", 0700);
        bundle.directory("artifacts", 0755);
        bundle.directory("home", 0755);

        this.inventoryBuilder.write(context.hosts(), context.resourceId(),
                !context.additionalResourceIds().isEmpty(), bundle);
        this.extraVarsBuilder.write(jobId, context, bundle);
        return bundle;
    }
}
