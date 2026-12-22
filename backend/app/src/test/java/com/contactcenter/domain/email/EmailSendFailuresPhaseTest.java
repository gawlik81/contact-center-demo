package com.contactcenter.domain.email;

import jakarta.mail.MessagingException;
import jakarta.mail.SendFailedException;
import org.eclipse.angus.mail.util.MailConnectException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.net.SocketTimeoutException;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("EmailSendFailures: klasyfikacja po FAZIE wysylki, nie po typie przyczyny (BE-401)")
class EmailSendFailuresPhaseTest {

    private static EmailSendService.EmailSendException wrap(Throwable cause) {
        return new EmailSendService.EmailSendException("SMTP", cause);
    }

    @Test
    @DisplayName("blad w fazie connect (nawet timeout odczytu powitania): na pewno nie wyslano")
    void connectPhaseIsCertainlyNotSent() {
        var timeout = new MessagingException("read", new SocketTimeoutException("Read timed out"));
        assertThat(EmailSendFailures.certainlyNotSent(wrap(new EmailSendServiceImpl.EmailNotSentException(timeout)))).isTrue();
    }

    @Test
    @DisplayName("timeout w fazie sendMessage (SocketTimeoutException, takze w MessagingException) : wynik nieznany")
    void sendPhaseTimeoutIsUnknown() {
        var timeout = new MessagingException("Can't send command", new SocketTimeoutException("Read timed out"));
        assertThat(EmailSendFailures.certainlyNotSent(wrap(timeout))).isFalse();
    }

    @Test
    @DisplayName("MailConnectException poza faza connect nie jest sam w sobie dowodem braku wysylki")
    void connectExceptionTypeAloneIsNotProof() {
        var e = new MailConnectException(new org.eclipse.angus.mail.util.SocketConnectException("x", null, "h", 25, 1));
        assertThat(EmailSendFailures.certainlyNotSent(wrap(e))).isFalse();
    }

    @Test
    @DisplayName("SendFailedException z przyczyna I/O (timeout w trakcie RCPT/DATA) : wynik nieznany; odpowiedz serwera 5xx: nie wyslano")
    void sendFailedWithIoCauseIsUnknown() {
        var io = new SendFailedException("x", new SocketTimeoutException("t"), null, new jakarta.mail.Address[0],
                new jakarta.mail.Address[0]);
        assertThat(EmailSendFailures.certainlyNotSent(wrap(io))).isFalse();
        var rejected = new SendFailedException("550", null, null, new jakarta.mail.Address[0], new jakarta.mail.Address[0]);
        assertThat(EmailSendFailures.certainlyNotSent(wrap(rejected))).isTrue();
    }

    @Test
    @DisplayName("odrzucenie po DATA przy przyjetych RCPT (validSent niepuste): wynik nieznany")
    void rejectionAfterDataWithAcceptedRecipientIsUnknown() throws Exception {
        var accepted = new jakarta.mail.Address[]{new jakarta.mail.internet.InternetAddress("a@example.com")};
        var rejected = new SendFailedException("554 transaction failed", null, accepted, new jakarta.mail.Address[0],
                new jakarta.mail.Address[0]);
        assertThat(EmailSendFailures.certainlyNotSent(wrap(rejected))).isFalse();
    }
}
