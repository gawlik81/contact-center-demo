package com.contactcenter.domain.email;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Properties;

/**
 * Time limits of every SMTP session used for sending e-mail (BE-401), configured by {@code email.smtp.*}.
 *
 * <ul>
 *   <li>{@code connect-timeout} (default 10 s): opening the TCP connection;</li>
 *   <li>{@code read-timeout} (default 15 s): waiting for ONE reply of the server (applies to every read, so a whole
 *       session can take longer than a single limit);</li>
 *   <li>{@code write-timeout} (default 30 s): ONE blocked socket write.</li>
 * </ul>
 *
 * <p>{@link SmtpTimeoutsValidator} checks at startup that {@code idempotency.stale-after} exceeds
 * {@link #sum()}.
 */
@Component
public class SmtpTimeouts {

    private final Duration connectTimeout;
    private final Duration readTimeout;
    private final Duration writeTimeout;

    public SmtpTimeouts(@Value("${email.smtp.connect-timeout:PT10S}") Duration connectTimeout,
                        @Value("${email.smtp.read-timeout:PT15S}") Duration readTimeout,
                        @Value("${email.smtp.write-timeout:PT30S}") Duration writeTimeout) {
        this.connectTimeout = requireValid("email.smtp.connect-timeout", connectTimeout);
        this.readTimeout = requireValid("email.smtp.read-timeout", readTimeout);
        this.writeTimeout = requireValid("email.smtp.write-timeout", writeTimeout);
    }

    /** Production defaults (10 s / 15 s / 30 s). */
    public static SmtpTimeouts defaults() {
        return new SmtpTimeouts(Duration.ofSeconds(10), Duration.ofSeconds(15), Duration.ofSeconds(30));
    }

    public Duration connectTimeout() {
        return connectTimeout;
    }

    public Duration readTimeout() {
        return readTimeout;
    }

    public Duration writeTimeout() {
        return writeTimeout;
    }

    /**
     * Server replies in one full transaction: greeting, EHLO, STARTTLS, EHLO, AUTH (up to 2 steps), MAIL, RCPT, DATA,
     * end of data, QUIT (QUIT does not wait, see {@link #applyTo}) - rounded up.
     */
    public static final int MAX_REPLIES = 12;

    /**
     * Budget compared with {@code idempotency.stale-after}: connect + {@link #MAX_REPLIES} x read + write. The
     * limits apply per reply / per blocked write, so one slow-but-alive server can use this much.
     */
    public Duration sum() {
        return connectTimeout.plus(readTimeout.multipliedBy(MAX_REPLIES)).plus(writeTimeout);
    }

    /**
     * Applies the limits to the JavaMail session properties. The sender always uses the {@code smtp} protocol
     * (SSL via {@code mail.smtp.ssl.enable}), so the {@code mail.smtp.*} keys are the only ones that count; the
     * {@code mail.smtps.*} keys are set too, so that switching the transport protocol cannot silently drop the limits.
     */
    public void applyTo(Properties props) {
        for (String protocol : new String[]{"smtp", "smtps"}) {
            // close() must not wait (up to another read timeout) for the reply to QUIT
            props.put("mail." + protocol + ".quitwait", "false");
            props.put("mail." + protocol + ".connectiontimeout", String.valueOf(connectTimeout.toMillis()));
            props.put("mail." + protocol + ".timeout", String.valueOf(readTimeout.toMillis()));
            props.put("mail." + protocol + ".writetimeout", String.valueOf(writeTimeout.toMillis()));
        }
    }

    private static Duration requireValid(String name, Duration value) {
        if (value == null || value.isZero() || value.isNegative() || value.toMillis() > Integer.MAX_VALUE) {
            throw new IllegalStateException(name + " must be a positive duration of at most "
                    + Integer.MAX_VALUE + " ms, got: " + value);
        }
        return value;
    }
}
