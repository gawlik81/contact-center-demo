package com.contactcenter.domain.tenant;

import com.contactcenter.domain.tenant.PushCredentialGateway.RemoteCredential;
import com.twilio.http.Request;
import com.twilio.http.Response;
import com.twilio.http.TwilioRestClient;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * BE-351: the SDK mapping of the gateway against a stubbed {@link TwilioRestClient} (no network): FCM v1 is created with
 * {@code Type=fcm} and the whole JSON as {@code Secret}; update changes the secret in place (POST to the existing SID,
 * never DELETE); discovery matches by type and friendly name.
 */
@DisplayName("BE-351: TwilioPushCredentialGateway - mapowanie na API Credentials (bez sieci)")
class TwilioPushCredentialGatewayTest {

    private static final String SID = "CR" + "a".repeat(32);
    private static final String CREDENTIAL_JSON = """
            {"sid":"%s","account_sid":"AC%s","friendly_name":"contact-center-agent-fcm","type":"fcm",
             "sandbox":null,"date_created":"2026-12-20T10:00:00Z","date_updated":"2026-12-21T11:00:00Z",
             "url":"https://chat.twilio.com/v2/Credentials/%s"}""".formatted(SID, "0".repeat(32), SID);

    private final TwilioPushCredentialGateway gateway = new TwilioPushCredentialGateway();

    private static TwilioRestClient clientAnswering(String json, int status) {
        TwilioRestClient client = mock(TwilioRestClient.class);
        when(client.getObjectMapper()).thenReturn(new com.fasterxml.jackson.databind.ObjectMapper()
                .registerModule(new com.fasterxml.jackson.datatype.jsr310.JavaTimeModule()));
        when(client.request(any(Request.class))).thenReturn(new Response(json, status));
        return client;
    }

    @Test
    @DisplayName("createFcm: POST z Type=fcm, FriendlyName i Secret = caly JSON; zwraca SID i date")
    void createSendsTypeFcmAndSecret() {
        TwilioRestClient client = clientAnswering(CREDENTIAL_JSON, 201);

        RemoteCredential created = gateway.createFcm(client, "contact-center-agent-fcm", "{\"fake\":\"json\"}");

        ArgumentCaptor<Request> request = ArgumentCaptor.forClass(Request.class);
        verify(client).request(request.capture());
        assertThat(request.getValue().getMethod().toString()).isEqualTo("POST");
        assertThat(request.getValue().getUrl()).endsWith("/v2/Credentials");
        assertThat(request.getValue().getPostParams())
                .containsEntry("Type", java.util.List.of("fcm"))
                .containsEntry("FriendlyName", java.util.List.of("contact-center-agent-fcm"))
                .containsEntry("Secret", java.util.List.of("{\"fake\":\"json\"}"));
        assertThat(created.sid()).isEqualTo(SID);
        assertThat(created.updatedAt()).isNotNull();
    }

    @Test
    @DisplayName("updateFcm: POST pod istniejacy SID (SID zachowany), nowy Secret; nie DELETE")
    void updateKeepsSid() {
        TwilioRestClient client = clientAnswering(CREDENTIAL_JSON, 200);

        RemoteCredential updated = gateway.updateFcm(client, SID, "contact-center-agent-fcm", "{\"fake\":\"v2\"}");

        ArgumentCaptor<Request> request = ArgumentCaptor.forClass(Request.class);
        verify(client).request(request.capture());
        assertThat(request.getValue().getMethod().toString()).isEqualTo("POST");
        assertThat(request.getValue().getUrl()).endsWith("/v2/Credentials/" + SID);
        assertThat(request.getValue().getPostParams()).containsEntry("Secret", java.util.List.of("{\"fake\":\"v2\"}"));
        assertThat(updated.sid()).isEqualTo(SID);
    }

    @Test
    @DisplayName("findFcm: dopasowanie po typie i nazwie; inna nazwa / inny typ = brak")
    void findMatchesTypeAndName() {
        String page = """
                {"credentials":[
                  {"sid":"CR%s","friendly_name":"other","type":"fcm"},
                  {"sid":"CR%s","friendly_name":"contact-center-agent-fcm","type":"apn"},
                  {"sid":"%s","friendly_name":"contact-center-agent-fcm","type":"fcm","date_updated":"2026-12-21T11:00:00Z"}],
                 "meta":{"page":0,"page_size":50,"first_page_url":"https://x","previous_page_url":null,"url":"https://x",
                         "next_page_url":null,"key":"credentials"}}""".formatted("1".repeat(32), "2".repeat(32), SID);

        Optional<RemoteCredential> found = gateway.findFcm(clientAnswering(page, 200), "contact-center-agent-fcm");
        assertThat(found).hasValueSatisfying(c -> assertThat(c.sid()).isEqualTo(SID));

        assertThat(gateway.findFcm(clientAnswering(page, 200), "nonexistent")).isEmpty();
    }

    @Test
    @DisplayName("L2: duplikaty o tej samej nazwie - wybor deterministyczny (najstarszy), ostrzezenie z liczba bez sekretow")
    void duplicatesPickOldestAndWarn() {
        String older = "CR" + "5".repeat(32);
        String newer = "CR" + "0".repeat(32);
        String page = """
                {"credentials":[
                  {"sid":"%s","friendly_name":"contact-center-agent-fcm","type":"fcm","date_created":"2026-12-22T10:00:00Z"},
                  {"sid":"%s","friendly_name":"contact-center-agent-fcm","type":"fcm","date_created":"2026-12-20T10:00:00Z"}],
                 "meta":{"page":0,"page_size":1000,"first_page_url":"https://x","previous_page_url":null,"url":"https://x",
                         "next_page_url":null,"key":"credentials"}}""".formatted(newer, older);

        ch.qos.logback.classic.Logger logger = (ch.qos.logback.classic.Logger)
                org.slf4j.LoggerFactory.getLogger(TwilioPushCredentialGateway.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            TwilioRestClient client = clientAnswering(page, 200);
            Optional<RemoteCredential> found = gateway.findFcm(client, "contact-center-agent-fcm");

            assertThat(found).hasValueSatisfying(c -> assertThat(c.sid()).isEqualTo(older));
            assertThat(gateway.findFcm(clientAnswering(page, 200), "contact-center-agent-fcm").get().sid())
                    .isEqualTo(older); // stable on repeat
            assertThat(appender.list).anySatisfy(e -> {
                assertThat(e.getLevel()).isEqualTo(ch.qos.logback.classic.Level.WARN);
                assertThat(e.getFormattedMessage()).contains("count=2").doesNotContain(older, newer);
            });
            ArgumentCaptor<Request> request = ArgumentCaptor.forClass(Request.class);
            verify(client).request(request.capture());
            assertThat(request.getValue().getQueryParams()).containsEntry("PageSize", java.util.List.of("1000"));
        } finally {
            logger.detachAppender(appender);
        }
    }
}
