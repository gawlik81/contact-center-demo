package com.contactcenter.security;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.context.EnvironmentAware;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.core.io.DefaultResourceLoader;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Component;

import java.security.PrivateKey;
import java.security.PublicKey;
import java.util.HashSet;
import java.util.Set;

/**
 * BE-385: on the {@code prod} profile the application does not start when the JWT signing key pair is the one
 * committed to the repository (anyone with the repository or the artifact could mint tokens), cannot be loaded, is
 * too small, or when the public and the private key are not a pair.
 *
 * <p>The decision is made on the key itself (SHA-256 fingerprint of the public key, also of the key derived from the
 * private one), not on the location: a copy of the repository PEM given through {@code JWT_*_KEY_VALUE} or a file
 * outside the artifact is refused too. A {@link BeanFactoryPostProcessor}: it fails before any bean exists, so before
 * Flyway and before any token is issued.
 *
 * <p>{@code app.jwt.allow-repository-key=true} downgrades only the "repository key" refusal to a warning. It exists
 * for the local demo, which runs on the {@code prod} profile ({@code docker-compose.local-demo.yml}). A dedicated flag,
 * not {@code app.encryption.allow-default-key}: it is a different risk (forged identities, not readable stored
 * secrets), and a flag copied for one of them must not silently open the other. An unreadable or mismatched pair is
 * never allowed.
 *
 * <p>Separate from {@code EncryptionSecretGuard} on purpose (different concern, different profile of failure).
 * Messages name variables and the {@code DEPLOYMENT.md} section, never key material.
 */
@Slf4j
@Component
@Profile("prod")
class JwtKeyGuard implements BeanFactoryPostProcessor, EnvironmentAware {

    static final String PUBLIC_VALUE_PROPERTY = "jwt.public-key-value";
    static final String PUBLIC_LOCATION_PROPERTY = "jwt.public-key-location";
    static final String PRIVATE_VALUE_PROPERTY = "jwt.private-key-value";
    static final String PRIVATE_LOCATION_PROPERTY = "jwt.private-key-location";
    static final String ALLOW_REPOSITORY_KEY_PROPERTY = "app.jwt.allow-repository-key";

    private Environment environment;
    private final ResourceLoader resourceLoader = new DefaultResourceLoader();

    @Override
    public void setEnvironment(Environment environment) {
        this.environment = environment;
    }

    @Override
    public void postProcessBeanFactory(ConfigurableListableBeanFactory beanFactory) {
        PublicKey publicKey;
        PrivateKey privateKey;
        PublicKey derived;
        try {
            publicKey = JwtKeyMaterial.parsePublic(require("public", "JWT_PUBLIC_KEY_VALUE / JWT_PUBLIC_KEY_LOCATION",
                    PUBLIC_VALUE_PROPERTY, PUBLIC_LOCATION_PROPERTY));
            privateKey = JwtKeyMaterial.parsePrivate(require("private", "JWT_PRIVATE_KEY_VALUE / JWT_PRIVATE_KEY_LOCATION",
                    PRIVATE_VALUE_PROPERTY, PRIVATE_LOCATION_PROPERTY));
            derived = JwtKeyMaterial.derivePublic(privateKey);
        } catch (JwtKeyMaterial.KeyProblem e) {
            throw refuse(e.getMessage());
        }
        if (!JwtKeyMaterial.samePublicKey(publicKey, derived)) {
            throw refuse("the public key does not belong to the private key (they are not a pair)");
        }
        if (JwtKeyMaterial.modulusBits(publicKey) < JwtKeyMaterial.MIN_MODULUS_BITS) {
            throw refuse("the RSA key is shorter than " + JwtKeyMaterial.MIN_MODULUS_BITS + " bits");
        }
        if (isRepositoryKey(publicKey)) {
            if (environment.getProperty(ALLOW_REPOSITORY_KEY_PROPERTY, Boolean.class, false)) {
                log.warn("[JWT] The signing key is the PUBLIC key pair from the repository ({}=true): anyone who has "
                        + "the repository can issue valid tokens. Local demo only.", ALLOW_REPOSITORY_KEY_PROPERTY);
                return;
            }
            throw refuse("the signing key pair is the one committed to the repository (publicly known)");
        }
    }

    /** True when the key is on the list of compromised keys or equals the key bundled in this artifact. */
    private boolean isRepositoryKey(PublicKey publicKey) {
        Set<String> known = new HashSet<>(JwtKeyMaterial.REPOSITORY_KEY_FINGERPRINTS);
        try {
            String bundled = JwtKeyMaterial.readPem(null, JwtKeyMaterial.BUNDLED_PUBLIC_KEY, resourceLoader);
            if (bundled != null) {
                known.add(JwtKeyMaterial.fingerprint(JwtKeyMaterial.parsePublic(bundled)));
            }
        } catch (JwtKeyMaterial.KeyProblem e) {
            // nothing bundled (own artifact without the files): the built-in list still applies
            log.debug("[JWT] No bundled key to compare with");
        }
        return known.contains(JwtKeyMaterial.fingerprint(publicKey));
    }

    private String require(String kind, String variables, String valueProperty, String locationProperty)
            throws JwtKeyMaterial.KeyProblem {
        String pem = JwtKeyMaterial.readPem(environment.getProperty(valueProperty, ""),
                environment.getProperty(locationProperty, ""), resourceLoader, variables);
        if (pem == null || pem.isBlank()) {
            throw new JwtKeyMaterial.KeyProblem("the " + kind + " key is not configured (" + variables + ")");
        }
        return pem;
    }

    private static IllegalStateException refuse(String problem) {
        return new IllegalStateException("JWT signing key: " + problem + ". The prod profile needs its own RSA key pair "
                + "(RS256, at least 2048 bits, private key in PKCS#8), the same on every instance: generate it with "
                + "openssl, keep it outside the repository and the image, and set JWT_PRIVATE_KEY_LOCATION and "
                + "JWT_PUBLIC_KEY_LOCATION (or the *_VALUE variables). See DEPLOYMENT.md, section "
                + "\"Klucze podpisu JWT\". Changing the key logs every user out.");
    }
}
