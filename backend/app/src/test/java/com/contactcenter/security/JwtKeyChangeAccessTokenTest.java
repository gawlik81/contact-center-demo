package com.contactcenter.security;

import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** BE-385 AC: an access token issued before a key change is rejected by the parser running on the new key. */
@DisplayName("BE-385: access token signed with the old key is rejected after a key change")
class JwtKeyChangeAccessTokenTest {

    private static final String ISSUER = "contact-center";

    private static KeyPair generate() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        return generator.generateKeyPair();
    }

    private static String token(KeyPair signer) {
        return Jwts.builder().subject("u@test.local").issuer(ISSUER)
                .expiration(Date.from(Instant.now().plus(15, ChronoUnit.MINUTES)))
                .claim(JwtParser.CLAIM_USER_ID, UUID.randomUUID().toString())
                .claim(JwtParser.CLAIM_ROLE, "AGENT")
                .signWith(signer.getPrivate()).compact();
    }

    private static JwtParser parserFor(KeyPair pair) {
        JwtParser parser = new JwtParser(new JwtProperties("", "", "", "", ISSUER, 900, 604800));
        parser.initWithPublicKey(pair.getPublic(), ISSUER);
        return parser;
    }

    @Test
    @DisplayName("old-key token: valid on the old key, JwtValidationException on the new key")
    void oldAccessTokenRejected() throws Exception {
        KeyPair oldKey = generate();
        KeyPair newKey = generate();
        String oldToken = token(oldKey);

        assertThat(parserFor(oldKey).parse(oldToken).role()).isEqualTo("AGENT");
        assertThatThrownBy(() -> parserFor(newKey).parse(oldToken)).isInstanceOf(JwtParser.JwtValidationException.class);
        assertThat(parserFor(newKey).parse(token(newKey)).role()).isEqualTo("AGENT");
    }
}
