package com.contactcenter.domain.plugin.runtime;

import com.contactcenter.domain.plugin.PluginContentDigest;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;

/** Test fixture helper: the catalog checksum (content digest, NOT a whole-file hash) of a test JAR. */
final class PluginTestDigest {

    private PluginTestDigest() {
    }

    static String of(byte[] jarBytes) {
        try {
            return PluginContentDigest.ofJar(jarBytes);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static String of(Path jar) {
        try {
            return PluginContentDigest.ofJar(jar);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
