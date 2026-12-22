package com.contactcenter.domain.email;

import com.contactcenter.api.email.dto.EmailReplyRequest;
import com.contactcenter.domain.exception.ResourceNotFoundException;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Serwis wysyłki wiadomości email przez SMTP.
 *
 * <p>Obsługuje:
 * <ul>
 *   <li>Wysyłkę odpowiedzi na wiadomości przychodzące (In-Reply-To, References) z opcjonalnymi załącznikami</li>
 *   <li>Generowanie unikalnego Message-ID dla każdej wysyłanej wiadomości</li>
 *   <li>Zapis wysłanej wiadomości jako OUTBOUND {@link EmailMessage} w DB</li>
 *   <li>Publikację eventu {@code email.sent} na RabbitMQ</li>
 * </ul>
 *
 * <p>Hasła SMTP są deszyfrowane tuż przed użyciem i NIE są logowane.
 */
public interface EmailSendService {

    /**
     * Wysyła odpowiedź na istniejącą wiadomość email, opcjonalnie z załącznikami.
     *
     * <p>Nagłówki {@code In-Reply-To} i {@code References} są ustawiane na podstawie
     * oryginalnej wiadomości dla poprawnego wątkowania w klientach email.
     * Jeśli lista {@code attachments} nie jest pusta, wiadomość jest wysyłana jako
     * {@code multipart/mixed} (alternative + attached files z S3).
     *
     * @param tenantId          UUID tenanta (z TenantContext)
     * @param originalMessageId UUID wiadomości oryginalnej (PK tabeli email_message)
     * @param bodyHtml          treść odpowiedzi w HTML
     * @param subject           temat odpowiedzi (przekazany przez klienta lub auto-generowany)
     * @param agentId           UUID agenta wysyłającego odpowiedź
     * @param attachments       lista załączników do dołączenia (null lub pusta = brak); każdy
     *                          {@code s3Key} jest walidowany PRZED wysyłką allow-listą prefiksu
     *                          tenanta (BE-143) — patrz {@code @throws} niżej
     * @return zapisana encja wiadomości OUTBOUND
     * @throws EmailAttachmentAccessDeniedException gdy którykolwiek {@code s3Key} nie należy do
     *                                               tenanta (BE-143) — całe żądanie jest odrzucane
     *                                               PRZED odczytem z S3 i wysyłką SMTP
     * @throws ResourceNotFoundException gdy oryginalna wiadomość nie istnieje
     * @throws EmailSendException        gdy wysyłka SMTP się nie powiedzie
     */
    EmailMessage sendReply(UUID tenantId, UUID originalMessageId, String bodyHtml, String subject,
                           UUID agentId, List<EmailReplyRequest.PendingAttachment> attachments);

    /**
     * Wysyła odpowiedź na istniejącą wiadomość email z użyciem szablonu Mustache.
     *
     * <p>Renderuje szablon (temat + treść HTML) z podanymi zmiennymi i wywołuje
     * {@link #sendReply} z wyrenderowanymi wartościami.
     *
     * @param tenantId          UUID tenanta (z TenantContext)
     * @param originalMessageId UUID wiadomości oryginalnej (PK tabeli email_message)
     * @param templateId        UUID szablonu email (z tabeli email_template)
     * @param variables         mapa zmiennych do podstawienia w szablonie
     * @param agentId           UUID agenta wysyłającego odpowiedź
     * @return zapisana encja wiadomości OUTBOUND
     * @throws ResourceNotFoundException gdy oryginalna wiadomość lub szablon nie istnieje
     * @throws TemplateRenderException   gdy brakuje wymaganych zmiennych szablonu
     * @throws EmailSendException        gdy wysyłka SMTP się nie powiedzie
     */
    EmailMessage sendReplyWithTemplate(UUID tenantId, UUID originalMessageId,
                                        UUID templateId, Map<String, Object> variables, UUID agentId);

    /**
     * Wysyła nową wiadomość email do podanego odbiorcy – bez powiązania z istniejącym wątkiem.
     *
     * <p>Nie ustawia nagłówków {@code In-Reply-To} ani {@code References}, dzięki czemu
     * wiadomość tworzy nowy wątek w kliencie email odbiorcy.
     *
     * @param tenantId  UUID tenanta (z TenantContext)
     * @param toAddress adres odbiorcy (format RFC 2822)
     * @param subject   temat wiadomości
     * @param bodyHtml  treść wiadomości w HTML
     * @param agentId   UUID agenta wysyłającego wiadomość
     * @return zapisana encja wiadomości OUTBOUND
     * @throws EmailAttachmentAccessDeniedException gdy którykolwiek {@code s3Key} nie należy do
     *                                               tenanta (BE-143) — całe żądanie jest odrzucane
     *                                               PRZED odczytem z S3 i wysyłką SMTP
     * @throws ResourceNotFoundException gdy tenant nie istnieje
     * @throws EmailSendException        gdy brak konfiguracji SMTP lub wysyłka się nie powiedzie
     */
    EmailMessage sendNew(UUID tenantId, String toAddress, String subject, String bodyHtml, UUID agentId,
                         List<EmailReplyRequest.PendingAttachment> attachments);

    /**
     * Wysyłka z web (BE-370): jak {@link #sendNew} (odbiorca {@code toAddress} i HTML bez zmian), ale z klientem
     * ({@code customerId}) - kontakt OUTBOUND powstaje powiązany z klientem.
     *
     * @throws ResourceNotFoundException gdy klient nie istnieje, jest zanonimizowany lub należy do innego tenanta
     */
    EmailMessage sendNewLinkedToCustomer(UUID tenantId, UUID customerId, String toAddress, String subject,
                                         String bodyHtml, UUID agentId,
                                         List<EmailReplyRequest.PendingAttachment> attachments);

    /**
     * Wysyłka z mobile (BE-370): adres wyłącznie z karty klienta (brak {@code toAddress} -> pierwszy poprawny;
     * podany musi być na karcie, bez rozróżniania wielkości liter), treść {@code bodyText} jako TEKST
     * escapowany po stronie serwera (nowe linie -> {@code <br>}, część text/plain zachowuje nowe linie).
     *
     * @throws ResourceNotFoundException gdy klient nie istnieje, jest zanonimizowany lub należy do innego tenanta
     * @throws com.contactcenter.domain.exception.BusinessValidationException (HTTP 422) gdy karta nie ma poprawnego
     *         adresu albo żądany adres nie należy do karty
     */
    EmailMessage sendNewToCustomer(UUID tenantId, UUID customerId, String toAddress, String subject, String bodyText,
                                   UUID agentId, List<EmailReplyRequest.PendingAttachment> attachments);

    /**
     * Failure AFTER the SMTP server accepted the message (saving the row, publishing {@code email.sent}; BE-391): the
     * e-mail has left, so the request must never be repeated automatically. The original failure is the cause; the HTTP
     * mapping is that of {@link EmailSendException} (500), as before for these rare failures of the second half.
     */
    class EmailPostSendFailureException extends EmailSendException {
        public EmailPostSendFailureException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** Wyjątek wysyłki email przez SMTP. */
    class EmailSendException extends RuntimeException {
        public EmailSendException(String message) {
            super(message);
        }

        public EmailSendException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
