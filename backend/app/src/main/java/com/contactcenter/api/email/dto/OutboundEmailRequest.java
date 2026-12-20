package com.contactcenter.api.email.dto;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.List;
import java.util.UUID;

/**
 * DTO żądania wysyłki nowej wiadomości email ad hoc (bez powiązania z istniejącym wątkiem).
 *
 * <p>Różnica od {@link EmailReplyRequest}: tu podajemy odbiorcę i temat explicite;
 * brak nagłówków In-Reply-To / References – tworzy nowy wątek emailowy.
 *
 * <p>Kontrakt treści i odbiorcy (BE-370) - dokładnie jedno z {@code bodyHtml} / {@code bodyText}:
 * <ul>
 *   <li>{@code bodyHtml} (web): HTML, jak zawsze. {@code toAddress} wymagany i dowolny poprawny. Opcjonalny
 *       {@code customerId} tylko wiąże kontakt z klientem (klient musi istnieć w tenancie).</li>
 *   <li>{@code bodyText} (mobile): zwykły tekst, escapowany po stronie serwera. {@code customerId} wymagany;
 *       adres wyłącznie z karty klienta (brak {@code toAddress} = pierwszy poprawny; podany musi być na karcie).</li>
 * </ul>
 * Naruszenia mają kształt walidacji body (422, mapa {@code errors} po polach).
 */
@OutboundEmailRequest.ValidOutboundEmail
public record OutboundEmailRequest(

        @Email(message = "Nieprawidłowy adres email odbiorcy")
        String toAddress,

        @NotBlank(message = "Temat jest wymagany")
        @Size(max = 500, message = "Temat nie może być dłuższy niż 500 znaków")
        String subject,

        String bodyHtml,

        /** Zwykły tekst (mobile); alternatywa dla {@code bodyHtml}, wymaga {@code customerId}. */
        String bodyText,

        UUID customerId,

        List<EmailReplyRequest.PendingAttachment> attachments
) {

    /** Reguły łączące pola (jedno z dwóch ciał, wymagane pola per tryb). */
    @Documented
    @Constraint(validatedBy = OutboundEmailRequestValidator.class)
    @Target(ElementType.TYPE)
    @Retention(RetentionPolicy.RUNTIME)
    public @interface ValidOutboundEmail {
        String message() default "Nieprawidłowe żądanie wysyłki";
        Class<?>[] groups() default {};
        Class<? extends Payload>[] payload() default {};
    }

    /** Walidator {@link ValidOutboundEmail}; każde naruszenie jest przypisane do konkretnego pola. */
    public static class OutboundEmailRequestValidator
            implements ConstraintValidator<ValidOutboundEmail, OutboundEmailRequest> {

        @Override
        public boolean isValid(OutboundEmailRequest r, ConstraintValidatorContext ctx) {
            if (r == null) {
                return true;
            }
            boolean html = r.bodyHtml() != null && !r.bodyHtml().isBlank();
            boolean text = r.bodyText() != null && !r.bodyText().isBlank();
            ctx.disableDefaultConstraintViolation();
            boolean valid = true;
            if (!html && !text) {
                valid = violation(ctx, "bodyHtml", "Treść wiadomości jest wymagana");
            } else if (html && text) {
                valid = violation(ctx, "bodyText", "Podaj tylko jedno z pól: bodyHtml, bodyText");
            }
            if (text && !html && r.customerId() == null) {
                valid = violation(ctx, "customerId", "customerId jest wymagany dla bodyText");
            }
            if (!text && (r.toAddress() == null || r.toAddress().isBlank())) {
                valid = violation(ctx, "toAddress", "Adres odbiorcy jest wymagany");
            }
            return valid;
        }

        private static boolean violation(ConstraintValidatorContext ctx, String field, String message) {
            ctx.buildConstraintViolationWithTemplate(message).addPropertyNode(field).addConstraintViolation();
            return false;
        }
    }
}
