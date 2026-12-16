package com.contactcenter.domain.recording;

import com.contactcenter.domain.contact.Contact;
import com.contactcenter.domain.contact.ContactService;
import com.contactcenter.domain.telephony.CallEvent;
import com.contactcenter.domain.telephony.TwilioMediaAccess;
import com.contactcenter.domain.voicebot.VoicebotClient;
import com.contactcenter.domain.websocket.WebSocketEventBroadcaster;
import com.contactcenter.infrastructure.config.S3Properties;
import com.contactcenter.security.TenantContext;
import com.contactcenter.support.JpaTestContext;
import com.contactcenter.support.PostgresTestDatabase;
import com.sun.net.httpserver.HttpServer;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectResponse;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectResponse;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

import java.io.OutputStream;
import java.lang.reflect.Method;
import java.net.InetSocketAddress;
import java.net.URI;
import java.sql.Connection;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * BE-314 on a REAL PostgreSQL (Testcontainers + full Flyway chain, V162): a late Twilio recording callback, the
 * {@code call.hangup} upload, the Whisper transcript and the late StatusCallback must not bring data back to a contact
 * whose data subject has been anonymised ({@code contact.anonymized_at}).
 *
 * <p>Real: Hibernate/transactions, the contact and transcription repositories (package-private in
 * {@code domain.contact}, reached by name), {@code RecordingServiceImpl}, {@code TwilioRecordingDownloadServiceImpl}
 * (with a local HTTP server standing in for Twilio) and the production {@code anonymize_customer} function. Stand-ins:
 * the S3 client (an in-memory set of keys), the voicebot, and {@code ContactService} (delegates to the real
 * repositories). The application pool runs as a restricted role under RLS; seeding and assertions use the superuser
 * pool.
 */
@DisplayName("BE-314: spozniony zapis nagrania/transkryptu po anonimizacji klienta (real DB)")
class Be314LateRecordingAfterAnonymizationIntegrationTest {

    private static final String TENANT_NAME = "Tenant BE-314 late ";
    private static final String BUCKET = "test-bucket";
    private static final String CONTACT_PKG = "com.contactcenter.domain.contact.";

    private static HikariDataSource superuserPool;
    private static HikariDataSource appPool;
    private static JdbcTemplate jdbc;
    private static AnnotationConfigApplicationContext ctx;
    private static Object contactRepo;
    private static Object transcriptionRepo;
    private static ExecutorService executor;

    private final Set<String> s3Objects = ConcurrentHashMap.newKeySet();
    private final AtomicInteger twilioHits = new AtomicInteger();
    private volatile Runnable duringUpload = () -> { };
    private volatile Runnable duringTranscription = () -> { };
    private volatile Optional<VoicebotClient.TranscribeResponse> whisper = Optional.empty();

    private S3Client s3Client;
    private VoicebotClient voicebot;
    private ContactService contactService;
    private RecordingServiceImpl recordingService;
    private TwilioRecordingDownloadServiceImpl downloadService;
    private HttpServer twilio;
    private String recordingUrl;

    private UUID tenant;
    private UUID customer;

    @BeforeAll
    static void start() throws Exception {
        superuserPool = PostgresTestDatabase.superuserPool(6);
        jdbc = new JdbcTemplate(superuserPool);
        String role = "be314_app";
        String password = PostgresTestDatabase.createRestrictedLoginRole(jdbc, role);
        appPool = PostgresTestDatabase.pool(role, password, 4);

        Class<?> contactRepoType = Class.forName(CONTACT_PKG + "ContactRepository");
        Class<?> transcriptionRepoType = Class.forName(CONTACT_PKG + "ContactTranscriptionRepository");
        ctx = JpaTestContext.create(appPool, new Class<?>[]{Contact.class},
                new Class<?>[]{contactRepoType, transcriptionRepoType}, c -> {
                    c.getBeanFactory().registerSingleton("jdbcTemplate", new JdbcTemplate(appPool));
                    c.getBeanFactory().registerSingleton("objectMapper", new tools.jackson.databind.ObjectMapper());
                });
        contactRepo = ctx.getBean(contactRepoType);
        transcriptionRepo = ctx.getBean(transcriptionRepoType);
        executor = Executors.newCachedThreadPool();
    }

    @AfterAll
    static void stop() {
        executor.shutdownNow();
        JpaTestContext.close(ctx);
        appPool.close();
        superuserPool.close();
    }

    @BeforeEach
    void setUp() throws Exception {
        tenant = PostgresTestDatabase.insertTenant(jdbc, TENANT_NAME + UUID.randomUUID());
        customer = UUID.randomUUID();
        jdbc.update("INSERT INTO customer (customer_id, tenant_id, first_name, last_name, phone, email, source) "
                + "VALUES (?, ?, 'Jan', 'BE314', ?::jsonb, '[]'::jsonb, 'MANUAL')",
                customer, tenant, "[\"+48501314" + (int) (Math.random() * 900 + 100) + "\"]");

        s3Objects.clear();
        twilioHits.set(0);
        duringUpload = () -> { };
        duringTranscription = () -> { };
        whisper = Optional.empty();

        s3Client = mock(S3Client.class);
        when(s3Client.putObject(any(PutObjectRequest.class), any(RequestBody.class))).thenAnswer(inv -> {
            s3Objects.add(((PutObjectRequest) inv.getArgument(0)).key());
            duringUpload.run();
            return PutObjectResponse.builder().build();
        });
        when(s3Client.deleteObject(any(DeleteObjectRequest.class))).thenAnswer(inv -> {
            s3Objects.remove(((DeleteObjectRequest) inv.getArgument(0)).key());
            return DeleteObjectResponse.builder().build();
        });
        S3Properties s3Properties = new S3Properties();
        s3Properties.setBucket(BUCKET);

        contactService = mock(ContactService.class);
        when(contactService.isContactAnonymized(any(), any()))
                .thenAnswer(inv -> call(contactRepo, "isAnonymized", inv.getArgument(0), inv.getArgument(1)));
        when(contactService.updateRecordingUrl(any(), any(), any())).thenAnswer(inv ->
                call(contactRepo, "updateRecordingUrl", inv.getArgument(0), inv.getArgument(1), inv.getArgument(2)));
        when(contactService.saveTranscription(any(), any(), any(), any())).thenAnswer(inv ->
                call(transcriptionRepo, "save", inv.getArgument(0), inv.getArgument(1), inv.getArgument(2),
                        inv.getArgument(3)));
        when(contactService.findContactIdByCallSid(any(), any())).thenAnswer(inv ->
                call(contactRepo, "findContactIdByCallSid", inv.getArgument(0), inv.getArgument(1)));
        when(contactService.findContactEntity(any(), any())).thenAnswer(inv -> {
            UUID id = inv.getArgument(0);
            boolean exists = Boolean.TRUE.equals(jdbc.queryForObject(
                    "SELECT EXISTS (SELECT 1 FROM contact WHERE contact_id = ?)", Boolean.class, id));
            return exists ? Optional.of(Contact.builder().contactId(id).tenantId(inv.<UUID>getArgument(1)).build())
                    : Optional.empty();
        });
        doBackfill();

        recordingService = spy(new RecordingServiceImpl(s3Client, mock(S3Presigner.class), s3Properties,
                mock(WebSocketEventBroadcaster.class)));
        recordingService.setContactService(contactService);

        twilio = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        twilio.createContext("/rec.mp3", exchange -> {
            twilioHits.incrementAndGet();
            byte[] audio = "FAKE_MP3".getBytes();
            exchange.sendResponseHeaders(200, audio.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(audio);
            }
        });
        twilio.start();
        recordingUrl = "http://localhost:" + twilio.getAddress().getPort() + "/rec.mp3";

        TwilioMediaAccess mediaAccess = mock(TwilioMediaAccess.class);
        when(mediaAccess.authorize(any(), any())).thenAnswer(inv ->
                new TwilioMediaAccess.AuthorizedRequest(URI.create(inv.getArgument(0)), "Basic test"));
        voicebot = mock(VoicebotClient.class);
        when(voicebot.transcribeFull(any(), eq("mp3"))).thenAnswer(inv -> {
            duringTranscription.run();
            return whisper;
        });
        downloadService = new TwilioRecordingDownloadServiceImpl(
                mediaAccess, s3Properties, s3Client, recordingService, Optional.of(voicebot));
        downloadService.setContactService(contactService);

        TenantContext.setTenantId(tenant);
    }

    /** The stand-in for the backfill, kept apart so that setUp stays readable. */
    private void doBackfill() {
        org.mockito.Mockito.doAnswer(inv -> call(contactRepo, "backfillCallSidInMetadata",
                inv.getArgument(0), inv.getArgument(1), inv.getArgument(2)))
                .when(contactService).backfillCallSidInMetadata(any(), any(), any());
    }

    @AfterEach
    void cleanUp() {
        TenantContext.clear();
        twilio.stop(0);
        PostgresTestDatabase.purgeContactsOfTenantsNamed(jdbc, TENANT_NAME + "%");
        jdbc.update("DELETE FROM audit_log WHERE tenant_id = ?", tenant);
    }

    // ------------------------------------------------------------------------------------------------------------
    // The bug: anonymisation -> recording callback
    // ------------------------------------------------------------------------------------------------------------

    @Test
    @DisplayName("anonimizacja -> callback nagrania z jawnym contactId: brak pobrania, recording_url, transkryptu i obiektu S3")
    void callbackAfterAnonymizationWithExplicitContactId() {
        UUID contact = insertContact("{\"sip_call_id\":\"CA314\"}");
        whisper = Optional.of(new VoicebotClient.TranscribeResponse("tajna tresc", "pl", 0.9));
        anonymize();

        downloadService.downloadAndStore(recordingUrl, "RE1", null, null, contact, tenant);

        assertNothingBack(contact);
        assertThat(twilioHits.get()).as("nagranie nie jest nawet pobierane z Twilio").isZero();
        verify(s3Client, never()).putObject(any(PutObjectRequest.class), any(RequestBody.class));
        verify(recordingService, never()).notifyRecordingReady(any(), any());
        verify(voicebot, never()).transcribeFull(any(), any());
    }

    @Test
    @DisplayName("anonimizacja -> callback nagrania z nazwa konferencji contact-{id}: to samo")
    void callbackAfterAnonymizationResolvedFromConferenceName() {
        UUID contact = insertContact("{\"sip_call_id\":\"CA314\"}");
        whisper = Optional.of(new VoicebotClient.TranscribeResponse("tajna tresc", "pl", 0.9));
        anonymize();
        TwilioRecordingDownloadServiceImpl spied = spy(downloadService);
        org.mockito.Mockito.doReturn(Optional.of(contact)).when(spied)
                .resolveContactIdFromConference("CF1", tenant);

        spied.downloadAndStore(recordingUrl, "RE1", null, "CF1", null, tenant);

        assertNothingBack(contact);
        assertThat(twilioHits.get()).isZero();
    }

    @Test
    @DisplayName("anonimizacja -> callback po CallSid: kontakt nie do znalezienia po wyczyszczonych metadanych, nic nie wraca")
    void callbackAfterAnonymizationByCallSid() {
        UUID contact = insertContact("{\"sip_call_id\":\"CA314\"}");
        anonymize();

        downloadService.downloadAndStore(recordingUrl, "RE1", "CA314", null, null, tenant);

        assertNothingBack(contact);
        assertThat(twilioHits.get()).isZero();
    }

    @Test
    @DisplayName("anonimizacja -> callback po spoznionym StatusCallback (sip_call_id dopisany ponownie): nadal nic nie wraca")
    void callbackAfterLateStatusCallbackStillBlocked() {
        UUID contact = insertContact("{\"sip_call_id\":\"CA314\"}");
        anonymize();
        // Even if something wrote the CallSid back (a PATCH), the marker still blocks the recording.
        jdbc.update("UPDATE contact SET channel_metadata = '{\"sip_call_id\":\"CA314\"}'::jsonb WHERE contact_id = ?",
                contact);

        downloadService.downloadAndStore(recordingUrl, "RE1", "CA314", null, null, tenant);

        assertNothingBack(contact);
        assertThat(twilioHits.get()).isZero();
    }

    // ------------------------------------------------------------------------------------------------------------
    // Anonymisation in the middle
    // ------------------------------------------------------------------------------------------------------------

    @Test
    @DisplayName("anonimizacja w trakcie uploadu: recording_url nie zapisany, wyslany obiekt S3 usuniety, brak transkryptu")
    void anonymizationDuringUpload() throws Exception {
        UUID contact = insertContact("{\"sip_call_id\":\"CA314\"}");
        whisper = Optional.of(new VoicebotClient.TranscribeResponse("tajna tresc", "pl", 0.9));
        duringUpload = this::anonymize;

        downloadService.downloadAndStoreSync(recordingUrl, "RE1", contact, tenant);

        assertThat(twilioHits.get()).isEqualTo(1);
        verify(s3Client).putObject(any(PutObjectRequest.class), any(RequestBody.class));
        assertNothingBack(contact);
        verify(voicebot, never()).transcribeFull(any(), any());
        verify(recordingService, never()).notifyRecordingReady(any(), any());
    }

    @Test
    @DisplayName("anonimizacja w trakcie transkrypcji (Whisper): transkrypt nie zapisany, recording_url wyzerowany, obiekt S3 usuniety")
    void anonymizationDuringTranscription() throws Exception {
        UUID contact = insertContact("{\"sip_call_id\":\"CA314\"}");
        whisper = Optional.of(new VoicebotClient.TranscribeResponse("tajna tresc", "pl", 0.9));
        duringTranscription = this::anonymize;

        downloadService.downloadAndStoreSync(recordingUrl, "RE1", contact, tenant);

        verify(voicebot).transcribeFull(any(), eq("mp3"));
        assertNothingBack(contact);
        verify(recordingService, never()).notifyRecordingReady(any(), any());
    }

    // ------------------------------------------------------------------------------------------------------------
    // Atomicity against the anonymisation: serialisation on the contact row
    // ------------------------------------------------------------------------------------------------------------

    @Test
    @DisplayName("zapis transkryptu czeka na trwajaca anonimizacje (blokada wiersza kontaktu) i po jej commicie nic nie wstawia")
    void transcriptWaitsForAnonymizationInFlight() throws Exception {
        UUID contact = insertContact("{\"sip_call_id\":\"CA314\"}");

        try (Connection c = superuserPool.getConnection()) {
            c.setAutoCommit(false);
            int holderPid;
            try (var st = c.prepareStatement("SELECT pg_backend_pid()")) {
                var rs = st.executeQuery();
                rs.next();
                holderPid = rs.getInt(1);
            }
            try (var st = c.prepareStatement("SELECT anonymize_customer(?::uuid, ?::uuid, NULL, FALSE)::text")) {
                st.setString(1, customer.toString());
                st.setString(2, tenant.toString());
                st.execute();
            }
            Future<Object> save = executor.submit(() -> {
                TenantContext.setTenantId(tenant);
                try {
                    return call(transcriptionRepo, "save", contact, tenant, "tresc", "pl");
                } finally {
                    TenantContext.clear();
                }
            });
            awaitBlockedBy(holderPid);
            assertThat(save.isDone()).isFalse();
            c.commit();

            assertThat(save.get(15, TimeUnit.SECONDS)).isEqualTo(false);
        }
        assertThat(transcripts(contact)).isZero();
    }

    @Test
    @DisplayName("anonimizacja czeka na trwajacy zapis transkryptu (prawdziwe repozytorium w trzymanej transakcji) i po jego commicie go usuwa")
    void anonymizationWaitsForTranscriptInFlight() throws Exception {
        UUID contact = insertContact("{\"sip_call_id\":\"CA314\"}");
        var tx = new org.springframework.transaction.support.TransactionTemplate(
                ctx.getBean(org.springframework.transaction.PlatformTransactionManager.class));
        var appJdbc = new JdbcTemplate(appPool);
        java.util.concurrent.CountDownLatch inserted = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.atomic.AtomicInteger holderPid = new java.util.concurrent.atomic.AtomicInteger();

        // The production repository runs inside a transaction that is held open: its share lock stays until commit.
        Future<Object> writer = executor.submit(() -> {
            TenantContext.setTenantId(tenant);
            try {
                return tx.execute(status -> {
                    holderPid.set(appJdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
                    Object saved = call(transcriptionRepo, "save", contact, tenant, "tresc", "pl");
                    inserted.countDown();
                    try {
                        release.await(30, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    return saved;
                });
            } finally {
                TenantContext.clear();
            }
        });
        assertThat(inserted.await(15, TimeUnit.SECONDS)).isTrue();
        Future<?> anonymization = executor.submit(this::anonymize);
        awaitBlockedBy(holderPid.get());
        assertThat(anonymization.isDone()).isFalse();
        release.countDown();

        assertThat(writer.get(15, TimeUnit.SECONDS)).isEqualTo(true);
        anonymization.get(15, TimeUnit.SECONDS);
        assertThat(transcripts(contact)).as("wstawiony tuz przed anonimizacja transkrypt zostal usuniety").isZero();
        assertThat(anonymizedAt(contact)).isNotNull();
    }

    /** Waits (up to 15 s) until some backend of this database is really blocked by the given backend pid. */
    private void awaitBlockedBy(int holderPid) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        while (System.nanoTime() < deadline) {
            Boolean blocked = jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM pg_stat_activity "
                    + "WHERE datname = current_database() AND ? = ANY(pg_blocking_pids(pid)))", Boolean.class,
                    holderPid);
            if (Boolean.TRUE.equals(blocked)) {
                return;
            }
            Thread.sleep(50);
        }
        throw new AssertionError("No backend became blocked by pid " + holderPid + " within 15 s");
    }

    // ------------------------------------------------------------------------------------------------------------
    // onCallHangup
    // ------------------------------------------------------------------------------------------------------------

    @Test
    @DisplayName("onCallHangup po anonimizacji: brak uploadu i recording_url")
    void hangupAfterAnonymization() {
        UUID contact = insertContact("{\"sip_call_id\":\"CA314\"}");
        anonymize();

        recordingService.onCallHangup(hangup(contact));

        assertNothingBack(contact);
        verify(s3Client, never()).putObject(any(PutObjectRequest.class), any(RequestBody.class));
        verify(recordingService, never()).notifyRecordingReady(any(), any());
    }

    @Test
    @DisplayName("onCallHangup z anonimizacja w trakcie uploadu: recording_url nie zapisany, obiekt S3 usuniety")
    void hangupAnonymizedDuringUpload() {
        UUID contact = insertContact("{\"sip_call_id\":\"CA314\"}");
        duringUpload = this::anonymize;

        recordingService.onCallHangup(hangup(contact));

        verify(s3Client).putObject(any(PutObjectRequest.class), any(RequestBody.class));
        assertNothingBack(contact);
        verify(recordingService, never()).notifyRecordingReady(any(), any());
    }

    @Test
    @DisplayName("regresja: onCallHangup zwyklego kontaktu uploaduje i zapisuje recording_url")
    void hangupOfPlainContact() {
        UUID contact = insertContact("{\"sip_call_id\":\"CA314\"}");

        recordingService.onCallHangup(hangup(contact));

        assertThat(recordingUrl(contact)).isNotNull();
        assertThat(s3Objects).containsExactly(recordingUrl(contact));
        verify(recordingService).notifyRecordingReady(contact, tenant);
    }

    // ------------------------------------------------------------------------------------------------------------
    // StatusCallback backfill
    // ------------------------------------------------------------------------------------------------------------

    @Test
    @DisplayName("spozniony StatusCallback po anonimizacji nie dopisuje sip_call_id")
    void lateStatusCallbackDoesNotBackfillCallSid() {
        UUID contact = insertContact("{\"sip_call_id\":\"CA314\"}");
        anonymize();
        assertThat(metadata(contact)).isEqualTo("{}");

        contactService.backfillCallSidInMetadata(contact, "CA314", tenant);

        assertThat(metadata(contact)).as("channel_metadata zostaje puste").isEqualTo("{}");
    }

    @Test
    @DisplayName("regresja: backfill sip_call_id kontaktu niezanonimizowanego (bez CallSid) dziala")
    void backfillOfPlainContactStillWorks() {
        UUID contact = insertContact("{}");

        contactService.backfillCallSidInMetadata(contact, "CA777", tenant);

        assertThat(metadata(contact)).contains("CA777");
    }

    // ------------------------------------------------------------------------------------------------------------
    // Regression: ordinary contacts
    // ------------------------------------------------------------------------------------------------------------

    @Test
    @DisplayName("regresja: kontakt niezanonimizowany (takze wychodzacy) zapisuje nagranie i transkrypt jak dotad")
    void plainContactStoresRecordingAndTranscript() throws Exception {
        UUID inbound = insertContact("{\"sip_call_id\":\"CA1\"}", "INBOUND");
        UUID outbound = insertContact("{\"sip_call_id\":\"CA2\"}", "OUTBOUND");
        whisper = Optional.of(new VoicebotClient.TranscribeResponse("tresc rozmowy", "pl", 0.9));

        downloadService.downloadAndStoreSync(recordingUrl, "RE1", inbound, tenant);
        downloadService.downloadAndStoreSync(recordingUrl, "RE2", outbound, tenant);

        for (UUID contact : new UUID[]{inbound, outbound}) {
            assertThat(recordingUrl(contact)).isNotNull();
            assertThat(s3Objects).contains(recordingUrl(contact));
            assertThat(transcripts(contact)).isEqualTo(1);
            verify(recordingService).notifyRecordingReady(contact, tenant);
        }
    }

    @Test
    @DisplayName("regresja: kontakt bez metadanych kanalu (nigdy nie mial CallSid) NIE jest traktowany jak zanonimizowany")
    void contactWithoutMetadataIsNotAnonymized() throws Exception {
        UUID contact = insertContact("{}");
        whisper = Optional.of(new VoicebotClient.TranscribeResponse("tresc rozmowy", "pl", 0.9));

        downloadService.downloadAndStoreSync(recordingUrl, "RE1", contact, tenant);

        assertThat(recordingUrl(contact)).isNotNull();
        assertThat(transcripts(contact)).isEqualTo(1);
    }

    @Test
    @DisplayName("saveTranscriptionIfAbsent (BE-307) po anonimizacji nic nie wstawia, przed nia wstawia raz")
    void saveIfAbsentRespectsMarker() {
        UUID plain = insertContact("{\"sip_call_id\":\"CA1\"}");
        Instant at = Instant.parse("2026-12-08T10:00:00.123456Z");

        assertThat(call(transcriptionRepo, "saveIfAbsent", plain, tenant, "tresc", "pl", at)).isEqualTo(true);
        assertThat(call(transcriptionRepo, "saveIfAbsent", plain, tenant, "tresc", "pl", at)).isEqualTo(false);
        assertThat(transcripts(plain)).isEqualTo(1);

        anonymize();
        assertThat(call(transcriptionRepo, "saveIfAbsent", plain, tenant, "inna tresc", "pl", at)).isEqualTo(false);
        assertThat(transcripts(plain)).isZero();
    }

    // ------------------------------------------------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------------------------------------------------

    private UUID insertContact(String metadataJson) {
        return insertContact(metadataJson, "INBOUND");
    }

    private UUID insertContact(String metadataJson, String direction) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO contact (contact_id, tenant_id, customer_id, channel, direction, status, "
                + "remote_address, channel_metadata, started_at) "
                + "VALUES (?, ?, ?, 'PHONE', ?, 'COMPLETED', '+48500000000', ?::jsonb, now())",
                id, tenant, customer, direction, metadataJson);
        return id;
    }

    private void anonymize() {
        jdbc.queryForObject("SELECT anonymize_customer(?, ?, NULL, FALSE)::text", String.class, customer, tenant);
    }

    private void assertNothingBack(UUID contact) {
        assertThat(recordingUrl(contact)).as("recording_url").isNull();
        assertThat(transcripts(contact)).as("transkrypty").isZero();
        assertThat(s3Objects).as("obiekty S3").isEmpty();
        assertThat(anonymizedAt(contact)).as("anonymized_at").isNotNull();
    }

    private String recordingUrl(UUID contact) {
        return jdbc.queryForObject("SELECT recording_url FROM contact WHERE contact_id = ?", String.class, contact);
    }

    private String metadata(UUID contact) {
        return jdbc.queryForObject("SELECT channel_metadata::text FROM contact WHERE contact_id = ?", String.class,
                contact).replace(" ", "");
    }

    private Object anonymizedAt(UUID contact) {
        return jdbc.queryForObject("SELECT anonymized_at FROM contact WHERE contact_id = ?", Object.class, contact);
    }

    private int transcripts(UUID contact) {
        return jdbc.queryForObject("SELECT count(*) FROM contact_transcription WHERE contact_id = ?", Integer.class,
                contact);
    }

    private CallEvent hangup(UUID contact) {
        return CallEvent.builder()
                .eventType(CallEvent.EventType.CALL_HANGUP)
                .callId("call-314")
                .tenantId(tenant)
                .metadata(Map.of("contactId", contact.toString()))
                .timestamp(Instant.parse("2026-12-09T10:00:00Z"))
                .build();
    }

    /** Calls a public method of a package-private bean by name and argument count (the beans live in another package). */
    private static Object call(Object bean, String name, Object... args) {
        Class<?> type = bean.getClass();
        while (type != null) {
            for (Method method : type.getDeclaredMethods()) {
                if (method.getName().equals(name) && method.getParameterCount() == args.length) {
                    try {
                        method.setAccessible(true);
                        return method.invoke(bean, args);
                    } catch (java.lang.reflect.InvocationTargetException e) {
                        if (e.getCause() instanceof RuntimeException re) {
                            throw re;
                        }
                        throw new IllegalStateException(e.getCause());
                    } catch (ReflectiveOperationException e) {
                        throw new IllegalStateException(e);
                    }
                }
            }
            type = type.getSuperclass();
        }
        throw new IllegalArgumentException("No method " + name + "/" + args.length + " on " + bean.getClass());
    }
}
