package com.contactcenter.golden;

import org.json.JSONException;
import org.skyscreamer.jsonassert.Customization;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;
import org.skyscreamer.jsonassert.comparator.CustomComparator;
import org.skyscreamer.jsonassert.comparator.JSONComparator;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;

/**
 * Helper of the "golden JSON" contract tests (BE-277).
 *
 * <p>The expected JSON lives in {@code src/test/resources/golden/...}. Comparison is semantic and STRICT
 * ({@link JSONCompareMode#STRICT}: no extra fields, array order matters, number/string types matter), so a
 * Jackson upgrade that turns an ISO date into a number, drops a null field or adds a field fails the test.
 * Any change of a golden file is a CONTRACT CHANGE (frontend / other backend instances) - see golden/README.md.
 *
 * <p><b>Regeneration (opt-in):</b> run with {@code -Dgolden.update=true}. Every golden assertion then OVERWRITES its
 * file with the actual output and ALWAYS fails with "golden updated - review git diff", so an update can never be
 * mistaken for a green run. Refused when the {@code CI} environment variable is set.
 */
public final class GoldenJson {

    private static final String UPDATE_PROPERTY = "golden.update";
    private static final Path SOURCE_DIR = Path.of("src", "test", "resources", "golden");

    private GoldenJson() {
    }

    /** Reads a golden file (path relative to {@code /golden/}) as UTF-8 text. */
    public static String read(String name) {
        String path = "/golden/" + name;
        try (InputStream in = GoldenJson.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("Missing golden file on classpath: " + path
                        + " (generate it once with -Dgolden.update=true and review it)");
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read golden file " + path, e);
        }
    }

    /** STRICT semantic comparison of {@code actual} with the golden file. */
    public static void assertMatches(String name, String actual) {
        updateIfRequested(name, actual);
        try {
            JSONAssert.assertEquals("Golden file " + name + " (a change is a contract change)",
                    read(name), actual, JSONCompareMode.STRICT);
        } catch (JSONException e) {
            throw new AssertionError("Not valid JSON: " + actual, e);
        }
    }

    /**
     * {@link #assertMatches} plus an EXACT text comparison with the golden file (trailing line break ignored). Use it
     * where the byte representation matters, not only the JSON value: e.g. numbers (JSONAssert reads
     * {@code 1793787330.123456000} as a double and would not notice a lost microsecond digit) or bytes that are signed
     * and forwarded verbatim through Redis.
     */
    public static void assertMatchesExactly(String name, String actual) {
        assertMatches(name, actual);
        String expected = read(name).replaceAll("\\R+$", "");
        if (!expected.equals(actual)) {
            throw new AssertionError("Golden file " + name + ": same JSON value but different text (byte "
                    + "representation changed).\nExpected: " + expected + "\n  Actual: " + actual);
        }
    }

    /**
     * STRICT comparison where the given field must exist and match the regex instead of an exact value (for values
     * that are inherently dynamic, e.g. {@code timestamp = Instant.now()}); the golden file holds a placeholder there.
     * Not updatable with {@code -Dgolden.update=true} (the placeholder would be overwritten): edit such files by hand.
     */
    public static void assertMatchesWithDynamic(String name, String actual, String field, Pattern format) {
        JSONComparator comparator = new CustomComparator(JSONCompareMode.STRICT,
                new Customization(field, (a, e) -> a instanceof String s && format.matcher(s).matches()));
        try {
            JSONAssert.assertEquals("Golden file " + name, read(name), actual, comparator);
        } catch (JSONException e) {
            throw new AssertionError("Not valid JSON: " + actual, e);
        }
    }

    private static void updateIfRequested(String name, String actual) {
        if (!Boolean.getBoolean(UPDATE_PROPERTY)) {
            return;
        }
        if (System.getenv("CI") != null) {
            throw new IllegalStateException("-D" + UPDATE_PROPERTY + "=true is refused on CI (CI env var is set)");
        }
        try {
            if (!Files.isDirectory(SOURCE_DIR)) {
                throw new IllegalStateException("Run from backend/app so that " + SOURCE_DIR.toAbsolutePath()
                        + " exists");
            }
            Path file = SOURCE_DIR.resolve(name);
            Files.createDirectories(file.getParent());
            Files.writeString(file, actual + "\n", StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot update golden file " + name, e);
        }
        throw new AssertionError("golden updated - review git diff: " + name);
    }
}
