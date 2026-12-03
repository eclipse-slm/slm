package org.eclipse.slm.ansible_service.service.app.workspace;

import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;

import java.io.ByteArrayOutputStream;
import java.io.IOException;

/** Serializes a WorkspaceBundle into a tar archive rooted at runner/. */
public final class TarWriter {

    private TarWriter() {
    }

    public static byte[] toTar(WorkspaceBundle bundle, int uid, int gid) {
        var out = new ByteArrayOutputStream();
        try (var tar = new TarArchiveOutputStream(out)) {
            tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX);
            // OpenShift-style uids (e.g. 1000680000) exceed the 7-digit octal ustar field
            tar.setBigNumberMode(TarArchiveOutputStream.BIGNUMBER_POSIX);
            putDirectory(tar, "runner/", 0755, uid, gid);
            for (var e : bundle.entries().entrySet()) {
                var entry = e.getValue();
                if (entry.directory()) {
                    putDirectory(tar, "runner/" + e.getKey() + "/", entry.mode(), uid, gid);
                } else {
                    var te = new TarArchiveEntry("runner/" + e.getKey());
                    te.setSize(entry.content().length);
                    te.setMode(TarArchiveEntry.DEFAULT_FILE_MODE & ~07777 | (entry.mode() & 07777));
                    te.setUserId(uid);
                    te.setGroupId(gid);
                    tar.putArchiveEntry(te);
                    tar.write(entry.content());
                    tar.closeArchiveEntry();
                }
            }
            tar.finish();
        } catch (IOException e) {
            throw new IllegalStateException("Cannot create workspace tar", e);
        }
        return out.toByteArray();
    }

    private static void putDirectory(TarArchiveOutputStream tar, String name, int mode, int uid, int gid) throws IOException {
        var te = new TarArchiveEntry(name);
        te.setMode(TarArchiveEntry.DEFAULT_DIR_MODE & ~07777 | (mode & 07777));
        te.setUserId(uid);
        te.setGroupId(gid);
        tar.putArchiveEntry(te);
        tar.closeArchiveEntry();
    }
}
