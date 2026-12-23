package com.contactcenter.domain.tenant;

import com.contactcenter.domain.exception.PushCredentialException;
import com.contactcenter.domain.exception.PushCredentialException.Code;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Structural check of the platform's Firebase service-account JSON before it is sent to Twilio (Twilio itself only
 * validates structure, BE-348). Error messages name fields only - never a value.
 */
@Component
class FcmServiceAccountValidator {

    private static final String[] REQUIRED_FIELDS = {"project_id", "private_key", "client_email"};

    private final ObjectMapper objectMapper;

    FcmServiceAccountValidator(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /** @throws PushCredentialException PUSH_PUBLISHER_KEY_MISSING (blank) or PUSH_PUBLISHER_KEY_INVALID */
    void validate(String json) {
        if (!StringUtils.hasText(json)) {
            throw new PushCredentialException(Code.PUSH_PUBLISHER_KEY_MISSING,
                    "Klucz FCM platformy nie jest skonfigurowany w srodowisku");
        }
        JsonNode root;
        try {
            root = objectMapper.readTree(json);
        } catch (RuntimeException e) {
            // The parser message may quote the offending text, so it is not propagated.
            throw invalid("klucz FCM platformy nie jest poprawnym JSON-em");
        }
        if (root == null || !root.isObject()) {
            throw invalid("klucz FCM platformy nie jest obiektem JSON");
        }
        if (!"service_account".equals(root.path("type").asString(""))) {
            throw invalid("pole 'type' musi miec wartosc 'service_account'");
        }
        for (String field : REQUIRED_FIELDS) {
            if (!StringUtils.hasText(root.path(field).asString(""))) {
                throw invalid("brak pola '" + field + "'");
            }
        }
        if (!root.path("private_key").asString("").contains("PRIVATE KEY")) {
            throw invalid("pole 'private_key' nie wyglada na klucz prywatny PEM");
        }
    }

    private static PushCredentialException invalid(String reason) {
        return new PushCredentialException(Code.PUSH_PUBLISHER_KEY_INVALID, "Nieprawidlowy klucz FCM: " + reason);
    }
}
