package com.contactcenter.domain.plugin;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipFile;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies that {@link PluginBytecodeScanner} (ASM) copes with class files produced by newer JDKs.
 * The backend runs on JDK 25 (class file major 69), so a plugin built with a default JDK 25 compiler
 * must not be rejected as "corrupted bytecode" only because the ASM version is too old.
 */
class PluginBytecodeScannerTest {

    private static final String ENTRY_POINT = "com.acme.AcmePlugin";

    /** Java 25 class file major version (Opcodes.V25 in ASM 9.9+). */
    private static final int JAVA_25_MAJOR = 69;
    private static final int JAVA_21_MAJOR = 65;

    @TempDir
    Path tempDir;

    @Test
    void scan_acceptsEntryPointCompiledForJava21() throws IOException {
        assertThat(scan(JAVA_21_MAJOR, false).violations()).isEmpty();
    }

    @Test
    void scan_acceptsEntryPointCompiledForJava25() throws IOException {
        assertThat(scan(JAVA_25_MAJOR, false).violations()).isEmpty();
    }

    @Test
    void scan_stillDetectsBlockedCallInJava25Bytecode() throws IOException {
        PluginBytecodeScanner.ScanResult result = scan(JAVA_25_MAJOR, true);

        assertThat(result.violations()).isNotEmpty();
        assertThat(result.violations()).noneMatch(v -> v.contains("Uszkodzony bytecode"));
    }

    private PluginBytecodeScanner.ScanResult scan(int major, boolean withSetAccessible) throws IOException {
        TestJarBuilder builder = TestJarBuilder.newJar().withClassFileVersion(major);
        if (withSetAccessible) {
            builder.withEntryPointClassUsingSetAccessible(ENTRY_POINT);
        } else {
            builder.withValidEntryPointClass(ENTRY_POINT);
        }
        Path jar = Files.createTempFile(tempDir, "plugin-", ".jar");
        Files.write(jar, builder.build());
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            return PluginBytecodeScanner.scan(zip, ENTRY_POINT);
        }
    }
}
