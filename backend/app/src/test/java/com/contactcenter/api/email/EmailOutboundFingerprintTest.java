package com.contactcenter.api.email;

import com.contactcenter.api.email.dto.EmailReplyRequest.PendingAttachment;
import com.contactcenter.api.email.dto.OutboundEmailRequest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * BE-391: the request fingerprint of {@code Idempotency-Key} is a canonical, Jackson independent form. The golden hash
 * below is a CONTRACT with clients that retry across deploys: if this test fails because a field was added to
 * {@link OutboundEmailRequest}, decide consciously (new field in the canonical form = new version tag in
 * {@code EmailController#outboundFingerprint} and a new golden value; otherwise leave the form alone).
 */
@DisplayName("Odcisk zadania wysylki e-maila (BE-391)")
class EmailOutboundFingerprintTest {

    private static final UUID CUSTOMER = UUID.fromString("33333333-3333-3333-3333-333333333333");

    private static OutboundEmailRequest request() {
        return new OutboundEmailRequest(null, "Temat", null, "Treść ąę", CUSTOMER,
                List.of(new PendingAttachment("email-attachments/t/pending/p/a.pdf", "a.pdf", "application/pdf", 12L)));
    }

    @Test
    @DisplayName("golden hash: stala, niezalezna od konfiguracji Jacksona i ksztaltu DTO")
    void goldenHash() {
        assertThat(EmailController.outboundFingerprint(request()))
                .isEqualTo("c16e41d288363b4c6551f0f1be60306b4f1043af85dcfa92f6d0d16cf21df6ef");
    }

    @Test
    @DisplayName("null i pusty napis, brak listy i pusta lista, kolejnosc zalacznikow: rozroznione / ujednolicone jawnie")
    void nullHandlingAndOrder() {
        OutboundEmailRequest nullSubjectBody = new OutboundEmailRequest(null, "T", null, "x", CUSTOMER, null);
        OutboundEmailRequest emptyHtml = new OutboundEmailRequest(null, "T", "", "x", CUSTOMER, null);
        assertThat(EmailController.outboundFingerprint(nullSubjectBody))
                .isNotEqualTo(EmailController.outboundFingerprint(emptyHtml));
        assertThat(EmailController.outboundFingerprint(new OutboundEmailRequest(null, "T", null, "x", CUSTOMER, null)))
                .isEqualTo(EmailController.outboundFingerprint(
                        new OutboundEmailRequest(null, "T", null, "x", CUSTOMER, List.of())));
        PendingAttachment a = new PendingAttachment("k1", "a", "t", 1);
        PendingAttachment b = new PendingAttachment("k2", "b", "t", 2);
        assertThat(EmailController.outboundFingerprint(new OutboundEmailRequest(null, "T", null, "x", CUSTOMER, List.of(a, b))))
                .isNotEqualTo(EmailController.outboundFingerprint(
                        new OutboundEmailRequest(null, "T", null, "x", CUSTOMER, List.of(b, a))));
    }

    @Test
    @DisplayName("granice pol sa jednoznaczne: (\"ab\",\"c\") != (\"a\",\"bc\")")
    void fieldBoundariesAreUnambiguous() {
        assertThat(EmailController.outboundFingerprint(new OutboundEmailRequest(null, "ab", "c", null, CUSTOMER, null)))
                .isNotEqualTo(EmailController.outboundFingerprint(new OutboundEmailRequest(null, "a", "bc", null, CUSTOMER, null)));
    }
}
