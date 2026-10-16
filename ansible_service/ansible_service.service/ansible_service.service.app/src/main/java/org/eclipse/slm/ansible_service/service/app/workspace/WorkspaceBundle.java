package org.eclipse.slm.ansible_service.service.app.workspace;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Self-contained ansible-runner private data dir. Keys are paths relative to /runner, values are file
 * contents with POSIX mode. Independent of any local filesystem, so it can be shipped to any launcher.
 * <p>
 * Paths must be relative, '/'-separated and normalised: no leading '/', no backslashes, no empty, '.' or
 * '..' segments and no NUL characters ({@link IllegalArgumentException} otherwise). Adding the same path
 * twice is a programming error and fails with {@link IllegalStateException}.
 */
public final class WorkspaceBundle {

    public record Entry(byte[] content, int mode, boolean directory) {
    }

    private final Map<String, Entry> entries = new LinkedHashMap<>();

    public WorkspaceBundle file(String path, String content, int mode) {
        return file(path, content.getBytes(StandardCharsets.UTF_8), mode);
    }

    public WorkspaceBundle file(String path, byte[] content, int mode) {
        return put(path, new Entry(content, mode, false));
    }

    public WorkspaceBundle directory(String path, int mode) {
        return put(path, new Entry(new byte[0], mode, true));
    }

    private WorkspaceBundle put(String path, Entry entry) {
        validatePath(path);
        if (this.entries.putIfAbsent(path, entry) != null) {
            throw new IllegalStateException("Workspace path added twice: " + path);
        }
        return this;
    }

    static void validatePath(String path) {
        if (path == null || path.isEmpty()) {
            throw new IllegalArgumentException("Workspace path must not be empty");
        }
        if (path.startsWith("/")) {
            throw new IllegalArgumentException("Workspace path must be relative: " + path);
        }
        if (path.indexOf('\\') >= 0 || path.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("Workspace path contains illegal characters: " + path);
        }
        for (var segment : path.split("/", -1)) {
            if (segment.isEmpty() || segment.equals(".") || segment.equals("..")) {
                throw new IllegalArgumentException("Workspace path contains empty, '.' or '..' segment: " + path);
            }
        }
    }

    public Map<String, Entry> entries() {
        return Collections.unmodifiableMap(this.entries);
    }

    public String text(String path) {
        var entry = this.entries.get(path);
        return entry == null ? null : new String(entry.content(), StandardCharsets.UTF_8);
    }
}
