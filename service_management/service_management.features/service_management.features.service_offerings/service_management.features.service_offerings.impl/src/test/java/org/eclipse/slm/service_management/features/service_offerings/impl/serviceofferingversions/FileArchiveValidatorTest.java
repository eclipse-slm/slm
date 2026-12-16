package org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions;

import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.zip.GZIPOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileArchiveValidatorTest {

    private static byte[] tarGz(String name, byte linkFlag, String linkName) throws IOException {
        var out = new ByteArrayOutputStream();
        try (var tar = new TarArchiveOutputStream(new GZIPOutputStream(out))) {
            var entry = new TarArchiveEntry(name, linkFlag);
            if (linkName != null) {
                entry.setLinkName(linkName);
            }
            entry.setSize(linkFlag == TarArchiveEntry.LF_NORMAL ? 2 : 0);
            tar.putArchiveEntry(entry);
            if (linkFlag == TarArchiveEntry.LF_NORMAL) {
                tar.write(new byte[]{'h', 'i'});
            }
            tar.closeArchiveEntry();
        }
        return out.toByteArray();
    }

    private static byte[] zip(String name) throws IOException {
        var out = new ByteArrayOutputStream();
        try (var zip = new ZipArchiveOutputStream(out)) {
            zip.putArchiveEntry(new ZipArchiveEntry(name));
            zip.write(new byte[]{'h', 'i'});
            zip.closeArchiveEntry();
        }
        return out.toByteArray();
    }

    @Test
    void detectsArchiveType() {
        assertThat(FileArchiveValidator.archiveTypeOf("a.tar.gz")).isEqualTo("tar.gz");
        assertThat(FileArchiveValidator.archiveTypeOf("A.TGZ")).isEqualTo("tar.gz");
        assertThat(FileArchiveValidator.archiveTypeOf("a.zip")).isEqualTo("zip");
        assertThat(FileArchiveValidator.archiveTypeOf("a.exe")).isNull();
        assertThat(FileArchiveValidator.archiveTypeOf(null)).isNull();
    }

    @Test
    void acceptsRegularArchives() throws IOException {
        assertThatCode(() -> FileArchiveValidator.validate("tar.gz",
                new ByteArrayInputStream(tarGz("app/run.py", TarArchiveEntry.LF_NORMAL, null)))).doesNotThrowAnyException();
        assertThatCode(() -> FileArchiveValidator.validate("zip",
                new ByteArrayInputStream(zip("app/run.py")))).doesNotThrowAnyException();
    }

    @Test
    void rejectsPathTraversalAndAbsolutePaths() throws IOException {
        assertThatThrownBy(() -> FileArchiveValidator.validate("tar.gz",
                new ByteArrayInputStream(tarGz("../evil", TarArchiveEntry.LF_NORMAL, null))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> FileArchiveValidator.validate("zip",
                new ByteArrayInputStream(zip("/etc/passwd"))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> FileArchiveValidator.validate("zip",
                new ByteArrayInputStream(zip("a/../../evil"))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsLinksInTar() throws IOException {
        assertThatThrownBy(() -> FileArchiveValidator.validate("tar.gz",
                new ByteArrayInputStream(tarGz("link", TarArchiveEntry.LF_SYMLINK, "/etc/passwd"))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("link");
    }

    @Test
    void rejectsNonArchives() {
        assertThatThrownBy(() -> FileArchiveValidator.validate("tar.gz", new ByteArrayInputStream("nope".getBytes())))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
