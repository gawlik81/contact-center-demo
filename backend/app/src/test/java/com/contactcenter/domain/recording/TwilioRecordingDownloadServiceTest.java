package com.contactcenter.domain.recording;

import com.contactcenter.domain.contact.ContactService;
import com.contactcenter.domain.telephony.TwilioMediaAccess;
import com.contactcenter.domain.tenant.TenantTwilioConfigDecrypted;
import com.contactcenter.domain.tenant.TenantTwilioConfigService;
import com.twilio.http.TwilioRestClient;
import com.twilio.rest.api.v2010.account.Conference;
import com.twilio.rest.api.v2010.account.ConferenceFetcher;
import com.contactcenter.infrastructure.config.S3Properties;
import com.contactcenter.infrastructure.config.TwilioProperties;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectResponse;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Testy jednostkowe dla TwilioRecordingDownloadService.
 *
 * <p>Testy HTTP używają wbudowanego {@code com.sun.net.httpserver.HttpServer}
 * (dostępny w JDK bez dodatkowych zależności) jako minimalnego serwera HTTP
 * symulującego odpowiedzi Twilio.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("TwilioRecordingDownloadService")
class TwilioRecordingDownloadServiceTest {

    @Mock
    private TwilioProperties twilioProperties;
    @Mock
    private TenantTwilioConfigService tenantTwilioConfigService;
    @Mock
    private S3Properties s3Properties;
    @Mock
    private S3Client s3Client;
    @Mock
    private RecordingService recordingService;
    @Mock
    private ContactService contactService;

    private TwilioRecordingDownloadServiceImpl service;

    // Minimalny serwer HTTP symulujący odpowiedzi Twilio
    private HttpServer httpServer;
    private int serverPort;

    @BeforeEach
    void setUp() throws IOException {
        service = new TwilioRecordingDownloadServiceImpl(
                localServerMediaAccess(), s3Properties, s3Client, recordingService,
                java.util.Optional.empty());
        service.setContactService(contactService);

        // Uruchom serwer HTTP na losowym porcie
        httpServer = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        serverPort = httpServer.getAddress().getPort();

        // Stub credentials Twilio (wymagane przez buildBasicAuthCredentials)
        when(twilioProperties.getAccountSid()).thenReturn("ACtest");
        when(twilioProperties.getAuthToken()).thenReturn("authtoken123");
        when(s3Properties.getBucket()).thenReturn("test-bucket");
        // Brak per-tenant config – fallback na globalne credentials
        when(tenantTwilioConfigService.getDecryptedConfig(any())).thenReturn(java.util.Optional.empty());
    }

    /** Real credential resolution; the URL rule additionally allows the local stand-in for Twilio. */
    private TwilioMediaAccess localServerMediaAccess() {
        return new TwilioMediaAccess(twilioProperties, tenantTwilioConfigService) {
            @Override
            protected boolean isTwilioMediaUri(java.net.URI uri) {
                return "localhost".equals(uri.getHost()) || super.isTwilioMediaUri(uri);
            }
        };
    }

    @AfterEach
    void tearDown() {
        if (httpServer != null) {
            httpServer.stop(0);
        }
    }

    // =========================================================================
    // buildS3Key
    // =========================================================================

    @Nested
    @DisplayName("buildS3Key()")
    class BuildS3Key {

        @Test
        @DisplayName("powinien zwrócić klucz S3 w formacie {tenantId}/{year}/{month}/{contactId}.mp3")
        void shouldBuildDeterministicKey() {
            UUID tenantId  = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000001");
            UUID contactId = UUID.fromString("bbbbbbbb-0000-0000-0000-000000000002");

            // RecordingService.buildS3Key deleguje do serwisu – stubujemy wynik
            when(recordingService.buildS3Key(tenantId, contactId, null))
                    .thenReturn("aaaaaaaa-0000-0000-0000-000000000001/2026/01/bbbbbbbb-0000-0000-0000-000000000002.mp3");

            String key = service.buildS3Key(tenantId, contactId);

            assertThat(key).isEqualTo(
                    "aaaaaaaa-0000-0000-0000-000000000001/2026/01/bbbbbbbb-0000-0000-0000-000000000002.mp3"
            );
        }

        @Test
        @DisplayName("klucz zawiera suffix .mp3 zawsze")
        void keyAlwaysEndsWithMp3() {
            UUID tenantId  = UUID.randomUUID();
            UUID contactId = UUID.randomUUID();

            when(recordingService.buildS3Key(tenantId, contactId, null))
                    .thenReturn(tenantId + "/2026/01/" + contactId + ".mp3");

            String key = service.buildS3Key(tenantId, contactId);

            assertThat(key).endsWith(".mp3");
        }
    }

    // =========================================================================
    // downloadAndStoreSync – scenariusz sukcesu
    // =========================================================================

    @Nested
    @DisplayName("downloadAndStoreSync() – scenariusze sukcesu")
    class DownloadAndStoreSyncSuccess {

        @Test
        @DisplayName("powinien pobrać plik z serwera HTTP, uploadować do S3 i zapisać klucz w DB")
        void shouldDownloadUploadAndSaveKey() throws Exception {
            // Arrange: serwer zwraca 200 z przykładowymi bajtami audio
            byte[] fakeAudio = "FAKE_MP3_CONTENT".getBytes(StandardCharsets.UTF_8);
            httpServer.createContext("/2010-04-01/Accounts/ACtest/Recordings/RE123.mp3", exchange -> {
                exchange.sendResponseHeaders(200, fakeAudio.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(fakeAudio);
                }
            });
            httpServer.start();

            UUID tenantId    = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000001");
            UUID contactId   = UUID.fromString("bbbbbbbb-0000-0000-0000-000000000002");
            String recordingSid = "RE123";
            String recordingUrl = "http://localhost:" + serverPort + "/2010-04-01/Accounts/ACtest/Recordings/RE123.mp3";
            String expectedKey  = "aaaaaaaa-0000-0000-0000-000000000001/2026/04/bbbbbbbb-0000-0000-0000-000000000002.mp3";

            when(recordingService.buildS3Key(tenantId, contactId, null)).thenReturn(expectedKey);
            when(s3Client.putObject(any(PutObjectRequest.class), any(RequestBody.class)))
                    .thenReturn(PutObjectResponse.builder().build());
            when(recordingService.saveRecordingUrlToContact(any(), any(), any())).thenReturn(true);

            // Act
            service.downloadAndStoreSync(recordingUrl, recordingSid, contactId, tenantId);

            // Assert: S3 putObject wywołany z poprawnym kluczem i bucketem
            ArgumentCaptor<PutObjectRequest> putCaptor = ArgumentCaptor.forClass(PutObjectRequest.class);
            verify(s3Client).putObject(putCaptor.capture(), any(RequestBody.class));

            PutObjectRequest putRequest = putCaptor.getValue();
            assertThat(putRequest.bucket()).isEqualTo("test-bucket");
            assertThat(putRequest.key()).isEqualTo(expectedKey);
            assertThat(putRequest.contentType()).isEqualTo("audio/mpeg");

            // Assert: klucz S3 zapisany w DB przez RecordingService
            ArgumentCaptor<String> keyCaptor = ArgumentCaptor.forClass(String.class);
            verify(recordingService).saveRecordingUrlToContact(
                    any(UUID.class), any(UUID.class), keyCaptor.capture());
            assertThat(keyCaptor.getValue()).isEqualTo(expectedKey);
        }
    }

    // =========================================================================
    // BE-314 – kontakt zanonimizowany (pełny przebieg na prawdziwej bazie: Be314LateRecording…IntegrationTest)
    // =========================================================================

    @Test
    @DisplayName("BE-314: kontakt zanonimizowany – nic nie jest pobierane ani uploadowane")
    void anonymisedContactIsSkippedBeforeDownload() throws Exception {
        UUID tenantId = UUID.randomUUID();
        UUID contactId = UUID.randomUUID();
        when(contactService.isContactAnonymized(contactId, tenantId)).thenReturn(true);

        service.downloadAndStoreSync("http://localhost:" + serverPort + "/RE1.mp3", "RE1", contactId, tenantId);

        org.mockito.Mockito.verifyNoInteractions(s3Client, recordingService);
    }

    @Test
    @DisplayName("BE-314: zapis recording_url odrzucony (anonimizacja w trakcie) – wysłany obiekt S3 usunięty, bez powiadomienia")
    void rejectedWriteDeletesUploadedObject() throws Exception {
        byte[] audio = "FAKE".getBytes(StandardCharsets.UTF_8);
        httpServer.createContext("/2010-04-01/Accounts/ACtest/Recordings/RE1.mp3", exchange -> {
            exchange.sendResponseHeaders(200, audio.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(audio);
            }
        });
        httpServer.start();
        UUID tenantId = UUID.randomUUID();
        UUID contactId = UUID.randomUUID();
        when(recordingService.buildS3Key(tenantId, contactId, null)).thenReturn("k/1.mp3");
        when(s3Client.putObject(any(PutObjectRequest.class), any(RequestBody.class)))
                .thenReturn(PutObjectResponse.builder().build());
        when(recordingService.saveRecordingUrlToContact(contactId, tenantId, "k/1.mp3")).thenReturn(false);

        service.downloadAndStoreSync("http://localhost:" + serverPort + "/2010-04-01/Accounts/ACtest/Recordings/RE1.mp3", "RE1", contactId, tenantId);

        verify(recordingService).deleteOrphanedObject(contactId, "k/1.mp3");
        verify(recordingService, org.mockito.Mockito.never()).notifyRecordingReady(any(), any());
    }

    // =========================================================================
    // downloadAndStoreSync – scenariusze błędów
    // =========================================================================

    @Nested
    @DisplayName("downloadAndStoreSync() – scenariusze błędów")
    class DownloadAndStoreSyncErrors {

        @Test
        @DisplayName("powinien rzucić IllegalStateException gdy Twilio zwróci HTTP 401")
        void shouldThrowWhenTwilioReturns401() throws Exception {
            // Response without body: -1 + close() so that the JDK 25 HttpServer actually flushes the
            // headers (a chunked response with an unclosed exchange hangs the client until timeout).
            httpServer.createContext("/2010-04-01/Accounts/ACtest/Recordings/RE_UNAUTH.mp3", exchange -> {
                exchange.sendResponseHeaders(401, -1);
                exchange.close();
            });
            httpServer.start();

            UUID tenantId  = UUID.randomUUID();
            UUID contactId = UUID.randomUUID();
            String recordingUrl = "http://localhost:" + serverPort + "/2010-04-01/Accounts/ACtest/Recordings/RE_UNAUTH.mp3";

            assertThatThrownBy(() ->
                    service.downloadAndStoreSync(recordingUrl, "RE_UNAUTH", contactId, tenantId))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("HTTP 401");

            // S3 ani DB nie powinny być wywołane
            verify(s3Client, never()).putObject(any(PutObjectRequest.class), any(RequestBody.class));
            verify(recordingService, never())
                    .saveRecordingUrlToContact(any(), any(), any());
        }

        @Test
        @DisplayName("powinien rzucić IllegalStateException gdy Twilio zwróci HTTP 404")
        void shouldThrowWhenTwilioReturns404() throws Exception {
            // Response without body: -1 + close() so that the JDK 25 HttpServer actually flushes the
            // headers (a chunked response with an unclosed exchange hangs the client until timeout).
            httpServer.createContext("/2010-04-01/Accounts/ACtest/Recordings/RE_NOTFOUND.mp3", exchange -> {
                exchange.sendResponseHeaders(404, -1);
                exchange.close();
            });
            httpServer.start();

            UUID tenantId  = UUID.randomUUID();
            UUID contactId = UUID.randomUUID();
            String recordingUrl = "http://localhost:" + serverPort + "/2010-04-01/Accounts/ACtest/Recordings/RE_NOTFOUND.mp3";

            assertThatThrownBy(() ->
                    service.downloadAndStoreSync(recordingUrl, "RE_NOTFOUND", contactId, tenantId))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("HTTP 404");
        }

        @Test
        @DisplayName("powinien rzucić IllegalStateException gdy brakuje Twilio credentials")
        void shouldThrowWhenCredentialsMissing() {
            when(twilioProperties.getAccountSid()).thenReturn("");
            when(twilioProperties.getAuthToken()).thenReturn("token");

            UUID tenantId  = UUID.randomUUID();
            UUID contactId = UUID.randomUUID();

            assertThatThrownBy(() ->
                    service.downloadAndStoreSync(
                            "http://localhost/recording.mp3", "RE_SID", contactId, tenantId))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("TWILIO_ACCOUNT_SID");
        }
    }

    @Test
    @DisplayName("URL spoza Twilio: żadne żądanie (i żadne credentials) nie wychodzi")
    void nonTwilioUrlIsNeverRequested() {
        var requests = new java.util.concurrent.atomic.AtomicInteger();
        httpServer.createContext("/", exchange -> {
            requests.incrementAndGet();
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        httpServer.start();
        var strict = new TwilioRecordingDownloadServiceImpl(
                new TwilioMediaAccess(twilioProperties, tenantTwilioConfigService),
                s3Properties, s3Client, recordingService, java.util.Optional.empty());
        strict.setContactService(contactService);

        assertThatThrownBy(() -> strict.downloadAndStoreSync(
                "http://localhost:" + serverPort + "/RE1.mp3", "RE1", UUID.randomUUID(), UUID.randomUUID()))
                .isInstanceOf(IllegalStateException.class);
        assertThat(requests).hasValue(0);
    }

    @Test
    @DisplayName("nagranie konferencji z kontaktem innego tenanta nie jest pobierane")
    void foreignConferenceContactIsIgnored() {
        UUID tenantId = UUID.randomUUID();
        UUID foreignContactId = UUID.randomUUID();
        var conference = org.mockito.Mockito.mock(com.twilio.rest.api.v2010.account.Conference.class);
        var fetcher = org.mockito.Mockito.mock(com.twilio.rest.api.v2010.account.ConferenceFetcher.class);
        when(conference.getFriendlyName()).thenReturn("contact-" + foreignContactId);
        when(fetcher.fetch()).thenReturn(conference);
        when(contactService.findContactEntity(foreignContactId, tenantId)).thenReturn(java.util.Optional.empty());

        try (var statics = org.mockito.Mockito.mockStatic(com.twilio.rest.api.v2010.account.Conference.class)) {
            statics.when(() -> com.twilio.rest.api.v2010.account.Conference.fetcher("CF1")).thenReturn(fetcher);

            service.downloadAndStore("http://localhost:" + serverPort + "/RE1.mp3", "RE1", null, "CF1",
                    null, tenantId);
        }

        verify(contactService).findContactEntity(foreignContactId, tenantId);
        verify(s3Client, never()).putObject(any(PutObjectRequest.class), any(RequestBody.class));
    }

    private static final String CONFERENCE_SID = "CF0123456789abcdef0123456789abcdef";
    private static final String TENANT_ACCOUNT_SID = "AC00000000000000000000000000000001";

    @Test
    @DisplayName("konferencja tenanta z własnym kontem jest szukana klientem tenanta")
    void conferenceLookupUsesTenantClient() {
        UUID tenantId = tenantWithOwnAccount();
        UUID contactId = UUID.randomUUID();
        var fetcher = conferenceFetcher();
        var conference = conferenceOf(contactId);
        var client = org.mockito.ArgumentCaptor.forClass(TwilioRestClient.class);
        when(fetcher.fetch(any(TwilioRestClient.class))).thenReturn(conference);

        resolveConference(fetcher, tenantId);

        verify(fetcher).fetch(client.capture());
        assertThat(client.getValue().getAccountSid()).isEqualTo(TENANT_ACCOUNT_SID);
        verify(fetcher, never()).fetch();
        verify(contactService).findContactEntity(contactId, tenantId);
    }

    @Test
    @DisplayName("gdy konta tenanta nie zawiera konferencji, sprawdzane jest konto platformy")
    void conferenceLookupFallsBackToPlatformAccount() {
        UUID tenantId = tenantWithOwnAccount();
        UUID contactId = UUID.randomUUID();
        var fetcher = conferenceFetcher();
        var conference = conferenceOf(contactId);
        when(fetcher.fetch(any(TwilioRestClient.class)))
                .thenThrow(new com.twilio.exception.ApiException("not found"));
        when(fetcher.fetch()).thenReturn(conference);

        resolveConference(fetcher, tenantId);

        verify(contactService).findContactEntity(contactId, tenantId);
    }

    @Test
    @DisplayName("błąd odczytu konfiguracji przerywa, bez przejścia na konto platformy")
    void conferenceLookupFailsOnConfigError() {
        UUID tenantId = UUID.randomUUID();
        var fetcher = conferenceFetcher();
        when(tenantTwilioConfigService.getDecryptedConfig(tenantId))
                .thenThrow(new IllegalStateException("db down"));

        resolveConference(fetcher, tenantId);

        verify(fetcher, never()).fetch();
        verify(contactService, never()).findContactEntity(any(), any());
    }

    private UUID tenantWithOwnAccount() {
        UUID tenantId = UUID.randomUUID();
        when(tenantTwilioConfigService.getDecryptedConfig(tenantId)).thenReturn(java.util.Optional.of(
                new TenantTwilioConfigDecrypted(TENANT_ACCOUNT_SID, "tenant-token", null, null, null, null, null)));
        return tenantId;
    }

    private static ConferenceFetcher conferenceFetcher() {
        return org.mockito.Mockito.mock(ConferenceFetcher.class);
    }

    private static Conference conferenceOf(UUID contactId) {
        Conference conference = org.mockito.Mockito.mock(Conference.class);
        org.mockito.Mockito.lenient().when(conference.getFriendlyName()).thenReturn("contact-" + contactId);
        return conference;
    }

    private void resolveConference(ConferenceFetcher fetcher, UUID tenantId) {
        try (var statics = org.mockito.Mockito.mockStatic(Conference.class)) {
            statics.when(() -> Conference.fetcher(CONFERENCE_SID)).thenReturn(fetcher);
            service.downloadAndStore("http://localhost:" + serverPort + "/unused.mp3", "RE1", null,
                    CONFERENCE_SID, null, tenantId);
        }
    }
}
