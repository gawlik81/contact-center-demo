package com.contactcenter.domain.plugin;

import com.contactcenter.domain.plugin.dto.ValidationResult;
import com.contactcenter.domain.plugin.dto.ValidationStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("PluginContentDigest - jedna definicja checksumu JAR-a dla uploadu i runtime")
class PluginContentDigestTest {

    /** sha256("a.txt" + "hello" + "b/c.txt" + "world") computed with sha256sum, independent of the code under test. */
    private static final String PINNED = "f9a271ad0be15c1a947e9612586c58cd7811616848132f109d6a9f90f45ffa6c";

    private static byte[] zip(Map<String, String> entries) throws IOException {
        try (ByteArrayOutputStream baos = new ByteArrayOutputStream();
             ZipOutputStream zos = new ZipOutputStream(baos)) {
            for (var e : entries.entrySet()) {
                zos.putNextEntry(new ZipEntry(e.getKey()));
                zos.write(e.getValue().getBytes(StandardCharsets.UTF_8));
                zos.closeEntry();
            }
            zos.finish();
            return baos.toByteArray();
        }
    }

    @Test
    @DisplayName("przypięta wartość: wpisy posortowane po nazwie, nazwa+bajty, manifest i katalogi pominięte, kolejność zapisu bez znaczenia")
    void pinnedValue() throws IOException {
        Map<String, String> entries = new LinkedHashMap<>();
        entries.put("b/c.txt", "world");
        entries.put("META-INF/plugin-manifest.json", "{\"checksumSha256\":\"ignored\"}");
        entries.put("a.txt", "hello");
        entries.put("dir/", "");

        byte[] jar = zip(entries);

        assertThat(PluginContentDigest.ofJar(jar)).isEqualTo(PINNED);
        Path file = Files.createTempFile("digest-test-", ".jar");
        try {
            Files.write(file, jar);
            assertThat(PluginContentDigest.ofJar(file)).isEqualTo(PINNED);
        } finally {
            Files.deleteIfExists(file);
        }
    }

    @Test
    @DisplayName("treść manifestu nie wpływa na digest, ale zmiana innego wpisu - tak")
    void manifestIgnoredContentCounts() throws IOException {
        String base = PluginContentDigest.ofJar(zip(Map.of("a.txt", "x", "META-INF/plugin-manifest.json", "1")));
        assertThat(PluginContentDigest.ofJar(zip(Map.of("a.txt", "x", "META-INF/plugin-manifest.json", "2"))))
                .isEqualTo(base);
        assertThat(PluginContentDigest.ofJar(zip(Map.of("a.txt", "y", "META-INF/plugin-manifest.json", "1"))))
                .isNotEqualTo(base);
    }

    @Test
    @DisplayName("REGRESJA: digest zgodny z walidacją uploadu (PluginValidationServiceImpl) i różny od hashu całego pliku")
    void matchesUploadValidationAndDiffersFromWholeFileHash() throws Exception {
        byte[] jar = TestJarBuilder.newJar()
                .withManifest(TestJarBuilder.validManifestFields("com.acme.Entry"))
                .withValidEntryPointClass("com.acme.Entry")
                .buildWithAutoChecksum();

        ValidationResult result = new PluginValidationServiceImpl().validate(jar, UUID.randomUUID());
        assertThat(result.status()).as(String.valueOf(result)).isEqualTo(ValidationStatus.VALIDATED);

        String digest = PluginContentDigest.ofJar(jar);
        String wholeFile = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(jar));
        assertThat(digest).isNotEqualTo(wholeFile);
    }

    @Test
    @DisplayName("limit rozmiaru po rozpakowaniu: przekroczenie rzuca wyróżnialny ContentTooLargeException")
    void uncompressedCapThrowsDedicatedException() throws IOException {
        byte[] jar = zip(Map.of("a.txt", "0123456789"));
        Path file = Files.createTempFile("digest-cap-", ".jar");
        try {
            Files.write(file, jar);
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> PluginContentDigest.ofJar(file, 5))
                    .isInstanceOf(PluginContentDigest.ContentTooLargeException.class);
            assertThat(PluginContentDigest.ofJar(file, 10)).isEqualTo(PluginContentDigest.ofJar(file));
        } finally {
            Files.deleteIfExists(file);
        }
    }

    @Test
    @DisplayName("upload: przekroczony limit po rozpakowaniu -> REJECTED z polskim komunikatem (nie 'niepoprawne ZIP')")
    void uploadRejectsOverCapWithClearMessage() {
        byte[] jar = TestJarBuilder.newJar()
                .withManifest(TestJarBuilder.validManifestFields("com.acme.Entry"))
                .withValidEntryPointClass("com.acme.Entry")
                .buildWithAutoChecksum();

        ValidationResult result = new PluginValidationServiceImpl(16).validate(jar, UUID.randomUUID());

        assertThat(result.status()).isEqualTo(ValidationStatus.REJECTED);
        assertThat(String.join(" ", result.validationErrors())).contains("po rozpakowaniu")
                .doesNotContain("nie jest poprawnym archiwum");
    }
}
