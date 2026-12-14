package com.contactcenter.domain.plugin.runtime;

import com.contactcenter.domain.plugin.PluginContentDigest;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Content digest of plugin JARs and the cheap "did the local copy change" pre-check (BE-246).
 *
 * <p>Two different questions, two different costs:
 * <ul>
 *   <li><em>Does the JAR we are about to load match the catalog?</em> - digested ONCE, from the bytes just downloaded
 *       ({@link PluginContentDigest}: entries minus the manifest, NOT a whole-file hash), compared with {@code plugin_version.checksum_sha256}. A mismatch refuses the
 *       load (the object storage does not revalidate on read, and an in-place overwrite changes the row and the object
 *       key in separate steps).</li>
 *   <li><em>Was the JAR replaced afterwards?</em> - reconciliation compares the checksum remembered in the handle with
 *       the one in the catalog (a string comparison, no I/O), and only {@link #localCopyChanged} touches the disk: a
 *       {@code stat} (size + mtime) every pass, a full hash ONLY when the stat differs from the one recorded at load.</li>
 * </ul>
 */
final class PluginJarIntegrity {

    private PluginJarIntegrity() {
    }

    /**
     * The ONE place where a catalog checksum ({@code plugin_version.checksum_sha256}) is normalized for comparison
     * (trim + lowercase). A missing/blank value is a broken catalog row: refuse the load with a controlled
     * {@link PluginActivationException} instead of an NPE.
     */
    static String normalizeDigest(String catalogChecksum) {
        if (catalogChecksum == null || catalogChecksum.isBlank()) {
            throw new PluginActivationException("Wersja pluginu nie ma checksumu w katalogu (odmowa ładowania)");
        }
        return catalogChecksum.trim().toLowerCase(java.util.Locale.ROOT);
    }

    /** Content digest of a JAR on disk (see {@link PluginContentDigest}; NOT a whole-file hash). */
    static String contentDigest(Path file) throws IOException {
        return PluginContentDigest.ofJar(file);
    }

    /** {@code size:mtimeMillis} of the file, or {@code null} when it cannot be read (deleted). */
    static String statOf(Path file) {
        try {
            return Files.size(file) + ":" + Files.getLastModifiedTime(file).toMillis();
        } catch (IOException e) {
            return null;
        }
    }

    /**
     * {@code true} when the local copy of the JAR no longer matches the checksum the handle was loaded with: the file
     * is gone, or its stat differs from {@code acceptedStat} AND its content hashes differently. Handles without a
     * recorded checksum (test handles) are never reported.
     *
     * @param acceptedStat stat already proven to hold the expected content (initially the stat recorded at load)
     */
    static boolean localCopyChanged(PluginInstanceHandle handle, String acceptedStat) {
        if (handle.jarContentDigest() == null || handle.localJarPath() == null) {
            return false;
        }
        String stat = statOf(handle.localJarPath());
        if (stat == null) {
            return true;
        }
        if (stat.equals(acceptedStat)) {
            return false;
        }
        try {
            return !handle.jarContentDigest().equalsIgnoreCase(contentDigest(handle.localJarPath()));
        } catch (IOException e) {
            return true;
        }
    }
}
