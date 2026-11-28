package com.contactcenter.domain.plugin;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HexFormat;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * THE content digest of a plugin JAR - the single definition shared by upload validation
 * ({@code PluginValidationServiceImpl}) and every runtime integrity check (download, local copy reuse, reload).
 *
 * <p><strong>This is NOT a SHA-256 of the whole file.</strong> The manifest ({@code META-INF/plugin-manifest.json})
 * carries the digest as its own field, so a whole-file hash cannot exist. The digest covers every non-directory ZIP
 * entry except the manifest, sorted by entry name (ordering of {@link ZipFile#entries()} is unspecified), feeding
 * SHA-256 with {@code UTF-8(entryName) || entryBytes} for each. The value is stored in
 * {@code plugin_version.checksum_sha256} and must never change for a given JAR: existing catalog rows depend on it
 * (see {@code PluginContentDigestTest} which pins a known value).
 *
 * <p><strong>Format is frozen.</strong> There are NO separators or length prefixes between the entry name and its
 * bytes (nor between entries), and the manifest is excluded. This is ambiguous in theory but cannot be changed
 * without re-computing every stored checksum and every plugin manifest (i.e. a data migration plus re-upload of all
 * plugins) - treat it as a fixed wire format.
 *
 * <p>Safety: entries are streamed in chunks (never fully buffered) and the total uncompressed size is capped, so a
 * zip bomb that passed the compressed-size gate cannot exhaust memory or CPU here.
 */
public final class PluginContentDigest {

    /** Manifest entry excluded from the digest (it holds the digest itself). */
    public static final String MANIFEST_ENTRY = "META-INF/plugin-manifest.json";

    /** Default cap on the total uncompressed bytes hashed (compressed JAR is capped at 50 MB by upload validation). */
    public static final long MAX_UNCOMPRESSED_BYTES = 512L * 1024 * 1024;

    /** The JAR expands beyond the allowed total uncompressed size (zip-bomb guard); distinguishable from corrupt ZIPs. */
    public static final class ContentTooLargeException extends IOException {
        private final long limitBytes;

        public ContentTooLargeException(long limitBytes) {
            super("JAR exceeds the maximum uncompressed size of " + limitBytes + " bytes");
            this.limitBytes = limitBytes;
        }

        public long getLimitBytes() {
            return limitBytes;
        }
    }

    private PluginContentDigest() {
    }

    /** Content digest (lowercase hex) of the JAR stored at {@code jarFile}. */
    public static String ofJar(Path jarFile) throws IOException {
        return ofJar(jarFile, MAX_UNCOMPRESSED_BYTES);
    }

    /** As {@link #ofJar(Path)} with an explicit cap on the total uncompressed size. */
    public static String ofJar(Path jarFile, long maxUncompressedBytes) throws IOException {
        try (ZipFile zip = new ZipFile(jarFile.toFile())) {
            return ofZip(zip, maxUncompressedBytes);
        }
    }

    /** Content digest (lowercase hex) of JAR bytes (spooled to a short-lived temp file, ZipFile needs random access). */
    public static String ofJar(byte[] jarBytes) throws IOException {
        Path tmp = Files.createTempFile("plugin-digest-", ".jar");
        try {
            Files.write(tmp, jarBytes);
            return ofJar(tmp);
        } finally {
            try {
                Files.deleteIfExists(tmp);
            } catch (IOException ignored) {
                // best effort
            }
        }
    }

    /** Content digest (lowercase hex) of an already opened ZIP. */
    public static String ofZip(ZipFile zipFile) throws IOException {
        return ofZip(zipFile, MAX_UNCOMPRESSED_BYTES);
    }

    /** As {@link #ofZip(ZipFile)} with an explicit cap; exceeding it throws {@link ContentTooLargeException}. */
    public static String ofZip(ZipFile zipFile, long maxUncompressedBytes) throws IOException {
        List<String> entryNames = new ArrayList<>();
        Enumeration<? extends ZipEntry> entries = zipFile.entries();
        while (entries.hasMoreElements()) {
            ZipEntry entry = entries.nextElement();
            if (!entry.isDirectory() && !MANIFEST_ENTRY.equals(entry.getName())) {
                entryNames.add(entry.getName());
            }
        }
        entryNames.sort(String::compareTo);

        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable in the JVM", e);
        }
        long total = 0;
        byte[] buffer = new byte[64 * 1024];
        for (String entryName : entryNames) {
            digest.update(entryName.getBytes(StandardCharsets.UTF_8));
            try (InputStream in = zipFile.getInputStream(zipFile.getEntry(entryName))) {
                int read;
                while ((read = in.read(buffer)) > 0) {
                    total += read;
                    if (total > maxUncompressedBytes) {
                        throw new ContentTooLargeException(maxUncompressedBytes);
                    }
                    digest.update(buffer, 0, read);
                }
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }
}
