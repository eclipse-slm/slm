package org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions;

import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.archivers.zip.ZipArchiveInputStream;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.zip.GZIPInputStream;

/**
 * Checks an uploaded file archive before it is stored: it has to be a readable tar.gz or zip, no entry may leave the
 * target directory (absolute path, {@code ..}) and tar archives must not contain links (symlink/hardlink escapes).
 */
public final class FileArchiveValidator {

    public static final String TAR_GZ = "tar.gz";
    public static final String ZIP = "zip";

    private FileArchiveValidator() {
    }

    /** @return {@code tar.gz} or {@code zip}, derived from the file name; {@code null} if not supported */
    public static String archiveTypeOf(String fileName) {
        if (fileName == null) {
            return null;
        }
        var name = fileName.toLowerCase();
        if (name.endsWith(".tar.gz") || name.endsWith(".tgz")) {
            return TAR_GZ;
        }
        if (name.endsWith(".zip")) {
            return ZIP;
        }
        return null;
    }

    /** @throws IllegalArgumentException if the archive is not acceptable */
    public static void validate(String archiveType, InputStream in) {
        try {
            if (TAR_GZ.equals(archiveType)) {
                try (var tar = new TarArchiveInputStream(new GZIPInputStream(new BufferedInputStream(in)))) {
                    var entry = tar.getNextEntry();
                    while (entry != null) {
                        checkPath(entry.getName());
                        if (entry.isSymbolicLink() || entry.isLink()) {
                            throw new IllegalArgumentException("Archive contains a link: " + entry.getName());
                        }
                        entry = tar.getNextEntry();
                    }
                }
            } else if (ZIP.equals(archiveType)) {
                try (var zip = new ZipArchiveInputStream(new BufferedInputStream(in))) {
                    var entry = zip.getNextEntry();
                    while (entry != null) {
                        checkPath(entry.getName());
                        entry = zip.getNextEntry();
                    }
                }
            } else {
                throw new IllegalArgumentException("Archive type not supported: " + archiveType);
            }
        } catch (IOException e) {
            throw new IllegalArgumentException("Archive is not readable as " + archiveType + ": " + e.getMessage(), e);
        }
    }

    private static void checkPath(String name) {
        var normalized = name.replace('\\', '/');
        if (normalized.startsWith("/") || normalized.matches("^[A-Za-z]:.*")) {
            throw new IllegalArgumentException("Archive entry with absolute path: " + name);
        }
        for (var part : normalized.split("/")) {
            if (part.equals("..")) {
                throw new IllegalArgumentException("Archive entry leaves the target directory: " + name);
            }
        }
    }
}
