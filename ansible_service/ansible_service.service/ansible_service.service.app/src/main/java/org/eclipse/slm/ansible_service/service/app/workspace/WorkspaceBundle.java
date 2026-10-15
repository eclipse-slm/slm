package org.eclipse.slm.ansible_service.service.app.workspace;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Self-contained ansible-runner private data dir. Keys are paths relative to /runner, values are file
 * contents with POSIX mode. Independent of any local filesystem, so it can be shipped to any launcher.
 */
public final class WorkspaceBundle {

    public record Entry(byte[] content, int mode, boolean directory) {
    }

    private final Map<String, Entry> entries = new LinkedHashMap<>();

    public WorkspaceBundle file(String path, String content, int mode) {
        return file(path, content.getBytes(StandardCharsets.UTF_8), mode);
    }

    public WorkspaceBundle file(String path, byte[] content, int mode) {
        this.entries.put(path, new Entry(content, mode, false));
        return this;
    }

    public WorkspaceBundle directory(String path, int mode) {
        this.entries.put(path, new Entry(new byte[0], mode, true));
        return this;
    }

    public Map<String, Entry> entries() {
        return Collections.unmodifiableMap(this.entries);
    }

    public String text(String path) {
        var entry = this.entries.get(path);
        return entry == null ? null : new String(entry.content(), StandardCharsets.UTF_8);
    }
}
