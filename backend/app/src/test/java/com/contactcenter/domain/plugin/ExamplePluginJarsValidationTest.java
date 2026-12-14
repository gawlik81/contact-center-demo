package com.contactcenter.domain.plugin;

import com.contactcenter.domain.plugin.dto.ValidationResult;
import com.contactcenter.domain.plugin.dto.ValidationStatus;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Runs the real example plugin JARs (built from {@code examples/plugins/*}) through the same
 * pipeline an upload goes through: manifest schema, content checksum, SDK version range and the
 * ASM bytecode scan - and asserts that every class was compiled for Java 25 (major 69).
 *
 * <p>The JARs are not committed, so each test is skipped when {@code target/*-plugin-*.jar} does
 * not exist (clean checkout / CI). Build them first with the two-step procedure from each
 * plugin's README, then run {@code mvn test -pl app -Dtest=ExamplePluginJarsValidationTest}.
 * The hermetic coverage of the pipeline itself lives in {@link PluginValidationServiceImplTest}
 * and {@link PluginBytecodeScannerTest} (in-memory {@link TestJarBuilder} JARs).
 */
class ExamplePluginJarsValidationTest {

    private static final int JAVA_25_MAJOR = 69;
    private static final String MANIFEST_ENTRY = "META-INF/plugin-manifest.json";
    private static final String PLACEHOLDER_CHECKSUM = "0".repeat(64);
    private static final UUID UPLOADED_BY = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000001");

    private final PluginValidationServiceImpl service = new PluginValidationServiceImpl();

    @TestFactory
    Stream<DynamicTest> builtExamplePluginsPassUploadValidationAndAreJava25() throws IOException {
        List<Path> jars = findBuiltJars();
        assumeTrue(!jars.isEmpty(), "No built example plugin JARs found (examples/plugins/*/target)");
        return jars.stream().map(jar -> DynamicTest.dynamicTest(jar.getFileName().toString(), () -> verify(jar)));
    }

    private void verify(Path jar) throws IOException {
        byte[] bytes = Files.readAllBytes(jar);

        ValidationResult result = service.validate(bytes, UPLOADED_BY);
        assertThat(result.status()).as("validation errors: %s", result.validationErrors())
                .isNotEqualTo(ValidationStatus.REJECTED);
        assertThat(result.validationErrors()).isEmpty();

        try (ZipFile zip = new ZipFile(jar.toFile())) {
            byte[] manifestBytes = zip.getInputStream(zip.getEntry(MANIFEST_ENTRY)).readAllBytes();
            PluginManifest manifest = PluginManifestValidator.validate(manifestBytes).manifest();
            assertThat(manifest.checksumSha256()).isNotEqualTo(PLACEHOLDER_CHECKSUM);
            assertThat(jar.getFileName().toString()).contains(manifest.version());

            int classes = 0;
            for (ZipEntry entry : Collections.list(zip.entries())) {
                if (!entry.getName().endsWith(".class")) {
                    continue;
                }
                classes++;
                assertThat(majorVersion(zip, entry)).as("class file major of %s", entry.getName())
                        .isEqualTo(JAVA_25_MAJOR);
            }
            assertThat(classes).isPositive();
        }
    }

    private static int majorVersion(ZipFile zip, ZipEntry entry) throws IOException {
        try (InputStream in = zip.getInputStream(entry); DataInputStream data = new DataInputStream(in)) {
            assertThat(data.readInt()).isEqualTo(0xCAFEBABE);
            data.readUnsignedShort(); // minor
            return data.readUnsignedShort();
        }
    }

    /** Locates {@code examples/plugins} by walking up from the working directory (repo root or backend/app). */
    private static List<Path> findBuiltJars() throws IOException {
        Path dir = Path.of("").toAbsolutePath();
        while (dir != null && !Files.isDirectory(dir.resolve("examples/plugins"))) {
            dir = dir.getParent();
        }
        if (dir == null) {
            return List.of();
        }
        try (Stream<Path> plugins = Files.list(dir.resolve("examples/plugins"))) {
            return plugins.map(p -> p.resolve("target")).filter(Files::isDirectory)
                    .flatMap(t -> {
                        try (Stream<Path> files = Files.list(t)) {
                            return files.filter(f -> f.getFileName().toString().matches(".*-plugin-[^/]*\\.jar"))
                                    .toList().stream();
                        } catch (IOException e) {
                            throw new java.io.UncheckedIOException(e);
                        }
                    }).sorted().toList();
        }
    }
}
