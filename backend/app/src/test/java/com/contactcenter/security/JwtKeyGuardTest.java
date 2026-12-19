package com.contactcenter.security;

import com.contactcenter.domain.user.AppUser;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("BE-385: prod refuses the repository JWT signing key")
class JwtKeyGuardTest {

    private static final String REPO_PUBLIC = "classpath:keys/public.pem";
    private static final String REPO_PRIVATE = "classpath:keys/private.pem";

    private static KeyPair own;
    private static KeyPair other;
    private static KeyPair small;

    @BeforeAll
    static void keys() throws Exception {
        own = generate(2048);
        other = generate(2048);
        small = generate(1024);
    }

    private static KeyPair generate(int bits) throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(bits);
        return generator.generateKeyPair();
    }

    private static String pem(String type, byte[] der) {
        return "-----BEGIN " + type + "-----\n" + Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(der)
                + "\n-----END " + type + "-----\n";
    }

    private static String publicPem(KeyPair pair) {
        return pem("PUBLIC KEY", pair.getPublic().getEncoded());
    }

    private static String privatePem(KeyPair pair) {
        return pem("PRIVATE KEY", pair.getPrivate().getEncoded());
    }

    private static String file(Path dir, String name, String content) throws Exception {
        return "file:" + Files.writeString(dir.resolve(name), content);
    }

    /** Refreshes a context with the guard and one ordinary bean; returns whether that bean was created. */
    private static boolean start(String profile, Map<String, Object> keyProperties, boolean allowRepositoryKey,
                                 AtomicBoolean beanCreated) {
        try (AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext()) {
            Map<String, Object> properties = new HashMap<>(keyProperties);
            properties.put(JwtKeyGuard.ALLOW_REPOSITORY_KEY_PROPERTY, allowRepositoryKey);
            ctx.getEnvironment().setActiveProfiles(profile);
            ctx.getEnvironment().getPropertySources().addFirst(new MapPropertySource("be385", properties));
            ctx.registerBean("writer", Object.class, () -> {
                beanCreated.set(true);
                return new Object();
            });
            ctx.register(JwtKeyGuard.class);
            ctx.refresh();
            return beanCreated.get();
        }
    }

    private static void startProd(Map<String, Object> keyProperties, boolean allowRepositoryKey) {
        start("prod", keyProperties, allowRepositoryKey, new AtomicBoolean());
    }

    private static Map<String, Object> locations(String publicKey, String privateKey) {
        return Map.of(JwtKeyGuard.PUBLIC_LOCATION_PROPERTY, publicKey, JwtKeyGuard.PRIVATE_LOCATION_PROPERTY, privateKey);
    }

    @Test
    @DisplayName("the repository key from the classpath is refused before any bean exists, naming variables and section")
    void repositoryKeyOnClasspath() {
        AtomicBoolean created = new AtomicBoolean();

        assertThatThrownBy(() -> start("prod", locations(REPO_PUBLIC, REPO_PRIVATE), false, created))
                .hasStackTraceContaining("JWT_PRIVATE_KEY_LOCATION")
                .hasStackTraceContaining("Klucze podpisu JWT")
                .hasStackTraceContaining("committed to the repository");
        assertThat(created).isFalse();
    }

    @Test
    @DisplayName("a COPY of the repository key as a file elsewhere is refused (decision is on the key, not the path)")
    void repositoryKeyCopiedToFile(@TempDir Path dir) throws Exception {
        String pub = file(dir, "pub.pem", new String(getClass().getResourceAsStream("/keys/public.pem").readAllBytes()));
        String priv = file(dir, "priv.pem", new String(getClass().getResourceAsStream("/keys/private.pem").readAllBytes()));

        assertThatThrownBy(() -> startProd(locations(pub, priv), false)).hasStackTraceContaining("repository");
    }

    @Test
    @DisplayName("a copy of the repository key through *_VALUE is refused, and the message holds no key material")
    void repositoryKeyAsValue() throws Exception {
        String pub = new String(getClass().getResourceAsStream("/keys/public.pem").readAllBytes());
        String priv = new String(getClass().getResourceAsStream("/keys/private.pem").readAllBytes());
        Map<String, Object> props = Map.of(JwtKeyGuard.PUBLIC_VALUE_PROPERTY, pub,
                JwtKeyGuard.PRIVATE_VALUE_PROPERTY, priv);

        assertThatThrownBy(() -> startProd(props, false)).satisfies(e -> {
            java.io.StringWriter stack = new java.io.StringWriter();
            e.printStackTrace(new java.io.PrintWriter(stack));
            assertThat(stack.toString()).contains("repository")
                    .doesNotContain(priv.lines().skip(1).findFirst().orElseThrow())
                    .doesNotContain(pub.lines().skip(1).findFirst().orElseThrow());
        });
    }

    @Test
    @DisplayName("the repository key passes with the local demo flag (warning only)")
    void repositoryKeyAllowedByFlag() {
        AtomicBoolean created = new AtomicBoolean();

        assertThat(start("prod", locations(REPO_PUBLIC, REPO_PRIVATE), true, created)).isTrue();
    }

    @Test
    @DisplayName("an own pair (files) is accepted and signs tokens the parser verifies")
    void ownPairFiles(@TempDir Path dir) throws Exception {
        String pub = file(dir, "pub.pem", publicPem(own));
        String priv = file(dir, "priv.pem", privatePem(own));

        assertThat(start("prod", locations(pub, priv), false, new AtomicBoolean())).isTrue();

        JwtProperties properties = new JwtProperties(pub, "", priv, "", "contact-center", 900, 604800);
        JwtService service = new JwtService(properties);
        service.init();
        JwtParser parser = new JwtParser(properties);
        parser.init();
        AppUser user = AppUser.builder().id(UUID.randomUUID()).tenantId(UUID.randomUUID())
                .email("a@b.pl").role(AppUser.UserRole.AGENT).build();
        assertThat(parser.parse(service.issueAccessToken(user, "t", false)).userId()).isEqualTo(user.getId());
    }

    @Test
    @DisplayName("an own pair given as *_VALUE is accepted (value wins over the default location)")
    void ownPairValues() {
        Map<String, Object> props = Map.of(JwtKeyGuard.PUBLIC_VALUE_PROPERTY, publicPem(own),
                JwtKeyGuard.PRIVATE_VALUE_PROPERTY, privatePem(own),
                JwtKeyGuard.PUBLIC_LOCATION_PROPERTY, REPO_PUBLIC, JwtKeyGuard.PRIVATE_LOCATION_PROPERTY, REPO_PRIVATE);

        assertThat(start("prod", props, false, new AtomicBoolean())).isTrue();
    }

    @Test
    @DisplayName("a private key that does not belong to the public key is refused, even with the flag")
    void mismatchedPair(@TempDir Path dir) throws Exception {
        String pub = file(dir, "pub.pem", publicPem(own));
        String priv = file(dir, "priv.pem", privatePem(other));

        assertThatThrownBy(() -> startProd(locations(pub, priv), false)).hasStackTraceContaining("not a pair");
        assertThatThrownBy(() -> startProd(locations(pub, priv), true)).hasStackTraceContaining("not a pair");
    }

    @Test
    @DisplayName("the repository public key with an own private key is a mismatch")
    void repositoryPublicWithOwnPrivate(@TempDir Path dir) throws Exception {
        String priv = file(dir, "priv.pem", privatePem(own));

        assertThatThrownBy(() -> startProd(locations(REPO_PUBLIC, priv), true)).hasStackTraceContaining("not a pair");
    }

    @Test
    @DisplayName("missing file, garbage and missing configuration are refused, even with the flag")
    void unloadableKeys(@TempDir Path dir) throws Exception {
        String pub = file(dir, "pub.pem", publicPem(own));
        String garbage = file(dir, "garbage.pem", "-----BEGIN PRIVATE KEY-----\nnot-base64-!!\n-----END PRIVATE KEY-----");

        assertThatThrownBy(() -> startProd(locations(pub, "file:" + dir.resolve("missing.pem")), true))
                .hasStackTraceContaining("cannot be read");
        assertThatThrownBy(() -> startProd(locations(pub, garbage), true))
                .hasStackTraceContaining("PKCS#8").satisfies(e -> assertThat(e.toString()).doesNotContain("not-base64"));
        assertThatThrownBy(() -> startProd(Map.of(), true)).hasStackTraceContaining("not configured");
    }

    @Test
    @DisplayName("a key shorter than 2048 bits is refused")
    void tooSmall(@TempDir Path dir) throws Exception {
        String pub = file(dir, "pub.pem", publicPem(small));
        String priv = file(dir, "priv.pem", privatePem(small));

        assertThatThrownBy(() -> startProd(locations(pub, priv), true)).hasStackTraceContaining("2048");
    }

    @Test
    @DisplayName("dev and test profiles are not checked")
    void otherProfilesUnaffected() {
        for (String profile : new String[]{"dev", "test"}) {
            assertThat(start(profile, locations(REPO_PUBLIC, REPO_PRIVATE), false, new AtomicBoolean())).isTrue();
        }
    }

    @Test
    @DisplayName("the key bundled in the artifact is on the list of repository keys")
    void bundledKeyIsListed() throws Exception {
        String pem = new String(getClass().getResourceAsStream("/keys/public.pem").readAllBytes());

        assertThat(JwtKeyMaterial.REPOSITORY_KEY_FINGERPRINTS)
                .contains(JwtKeyMaterial.fingerprint(JwtKeyMaterial.parsePublic(pem)));
    }
}
