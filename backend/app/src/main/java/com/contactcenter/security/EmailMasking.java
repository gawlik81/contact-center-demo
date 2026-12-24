package com.contactcenter.security;

/** Masks an e-mail address for log lines: {@code jan.kowalski@firma.pl} becomes {@code j***@firma.pl}. */
public final class EmailMasking {

    private EmailMasking() {
    }

    public static String mask(String email) {
        if (email == null || email.isBlank()) {
            return "<none>";
        }
        String trimmed = email.trim();
        int at = trimmed.indexOf('@');
        if (at < 1) {
            return "***";
        }
        return trimmed.charAt(0) + "***" + trimmed.substring(at);
    }
}
