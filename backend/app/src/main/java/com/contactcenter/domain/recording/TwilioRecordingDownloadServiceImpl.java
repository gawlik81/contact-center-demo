package com.contactcenter.domain.recording;

import com.contactcenter.domain.telephony.TwilioMediaAccess;
import com.contactcenter.domain.contact.ContactService;
import com.contactcenter.domain.voicebot.VoicebotClient;
import com.contactcenter.infrastructure.config.S3Properties;
import com.contactcenter.security.TenantContext;
import com.twilio.exception.ApiException;
import com.twilio.exception.TwilioException;
import com.twilio.http.TwilioRestClient;
import com.twilio.rest.api.v2010.account.Conference;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Lazy;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;


@Slf4j
@Service
@ConditionalOnProperty(name = "twilio.enabled", havingValue = "true")
class TwilioRecordingDownloadServiceImpl implements TwilioRecordingDownloadService {

    /** Timeout HTTP na połączenie z Twilio API. */
    private static final Duration HTTP_CONNECT_TIMEOUT = Duration.ofSeconds(10);

    /** Timeout HTTP na odczyt ciała odpowiedzi (nagrania mogą być duże). */
    private static final Duration HTTP_READ_TIMEOUT = Duration.ofSeconds(120);

    private final TwilioMediaAccess twilioMediaAccess;
    private final S3Properties s3Properties;
    private final S3Client s3Client;
    private final RecordingService recordingService;

    /**
     * Wstrzykiwany przez setter z {@code @Lazy} aby uniknąć cyklicznej zależności:
     * ContactServiceImpl → TwilioTelephonyAdapter → TwilioRecordingDownloadService → ContactService.
     */
    private ContactService contactService;

    @Autowired
    @Lazy
    public void setContactService(ContactService contactService) {
        this.contactService = contactService;
    }

    /**
     * Klient voicebota do transkrypcji Whisper.
     * Wstrzykiwany jako Optional – dostępny tylko gdy {@code voicebot.enabled=true}.
     * Gdy voicebot jest wyłączony, transkrypcja jest pomijana bez błędu.
     */
    private final Optional<VoicebotClient> voicebotClient;

    /**
     * Klient HTTP współdzielony w obrębie serwisu – tworzony raz w konstruktorze.
     *
     * <p>Tworzenie {@link HttpClient} per-call jest kosztowne: alokuje pulę wątków
     * i zasoby selektora NIO. Współdzielony klient jest bezpieczny wątkowo.
     */
    private final HttpClient httpClient;

    TwilioRecordingDownloadServiceImpl(
            TwilioMediaAccess twilioMediaAccess,
            S3Properties s3Properties,
            S3Client s3Client,
            RecordingService recordingService,
            Optional<VoicebotClient> voicebotClient) {
        this.twilioMediaAccess = twilioMediaAccess;
        this.s3Properties = s3Properties;
        this.s3Client = s3Client;
        this.recordingService = recordingService;
        this.voicebotClient = voicebotClient;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(HTTP_CONNECT_TIMEOUT)
                .build();
    }

    // =========================================================================
    // Publiczne API – używane przez TwilioWebhookController
    // =========================================================================

    @Override
    @Async("applicationTaskExecutor")
    public void downloadAndStore(
            String twilioRecordingUrl,
            String recordingSid,
            String callSid,
            String conferenceSid,
            UUID contactId,
            UUID tenantId) {

        log.info("[TwilioRecDownload] Start async pobierania: contactId={}, callSid={}, " +
                 "conferenceSid={}, recordingSid={}, tenantId={}",
                contactId, callSid, conferenceSid, recordingSid, tenantId);

        // Gdy contactId nie jest jeszcze znany (nagranie konferencji bez callSid),
        // spróbuj odnaleźć go przez:
        //   1. channel_metadata->>'sip_call_id' gdy mamy callSid
        //   2. Twilio Conference API (FriendlyName = "contact-{UUID}") gdy mamy tylko conferenceSid
        // Oba wywołania odbywają się tu, w wątku @Async – nie blokują Tomcata.
        UUID resolvedContactId = contactId;
        if (resolvedContactId == null) {
            if (StringUtils.hasText(callSid)) {
                resolvedContactId = contactService.findContactIdByCallSid(callSid, tenantId)
                        .orElse(null);
                if (resolvedContactId == null) {
                    log.warn("[TwilioRecDownload] Nie znaleziono contactId dla callSid={}, tenantId={}. " +
                             "Nagranie nie zostanie zapisane.", callSid, tenantId);
                    return;
                }
            } else if (StringUtils.hasText(conferenceSid)) {
                // The conference lookup is not tenant-scoped: keep only a contact owned by this tenant.
                resolvedContactId = resolveContactIdFromConference(conferenceSid, tenantId)
                        .filter(id -> contactService.findContactEntity(id, tenantId).isPresent())
                        .orElse(null);
                if (resolvedContactId == null) {
                    log.warn("[TwilioRecDownload] Nie udało się rozwiązać contactId z conferenceSid={}. " +
                             "Nagranie nie zostanie zapisane.", conferenceSid);
                    return;
                }
            } else {
                log.warn("[TwilioRecDownload] Brak callSid, conferenceSid i contactId – " +
                         "nagranie nie może zostać powiązane z kontaktem. recordingSid={}",
                        recordingSid);
                return;
            }
        }

        TenantContext.setTenantId(tenantId);
        try {
            downloadAndStoreSync(twilioRecordingUrl, recordingSid, resolvedContactId, tenantId);
        } catch (Exception e) {
            log.error("[TwilioRecDownload] Błąd pobierania/uploadowania nagrania: " +
                      "contactId={}, recordingSid={}, tenantId={}, error={}",
                    resolvedContactId, recordingSid, tenantId, e.getMessage(), e);
        } finally {
            TenantContext.clear();
        }
    }

    /**
     * Pobiera contactId z nazwy konferencji Twilio przez Twilio API.
     *
     * <p>Nazwa konferencji jest deterministyczna: {@code "contact-{contactId}"}.
     * Twilio nie zwraca nazwy konferencji w recording callback – jedynym identyfikatorem
     * jest {@code ConferenceSid} (CF...). Metoda pobiera {@code FriendlyName} przez
     * {@link Conference#fetcher(String)} i parsuje z niego UUID kontaktu.
     *
     * <p>Konferencja jest szukana na koncie Twilio tenanta, a gdy tam jej nie ma – na koncie platformy
     * (tenant z własną konfiguracją może mieć część ruchu na koncie globalnym).
     *
     * <p>Wywoływana <strong>wyłącznie</strong> w wątku {@code @Async} –
     * timeout Twilio SDK (30s) nie blokuje puli wątków Tomcata.
     *
     * @param conferenceSid Twilio Conference SID (CF...)
     * @param tenantId      tenant z URL callbacku – wybiera konto Twilio
     * @return Optional z UUID contactId lub empty przy błędzie Twilio API lub złym formacie nazwy
     */
    // Package-private (visible for testing): the test replaces the Twilio SDK call with a spy.
    Optional<UUID> resolveContactIdFromConference(String conferenceSid, UUID tenantId) {
        try {
            Conference conference = fetchConference(conferenceSid, tenantId);
            String friendlyName = conference.getFriendlyName();
            log.debug("[TwilioRecDownload] FriendlyName konferencji {}: {}", conferenceSid, friendlyName);

            if (friendlyName == null || !friendlyName.startsWith("contact-")) {
                log.warn("[TwilioRecDownload] Nieoczekiwany format FriendlyName konferencji: " +
                         "conferenceSid={}, friendlyName={}", conferenceSid, friendlyName);
                return Optional.empty();
            }

            UUID contactId = UUID.fromString(friendlyName.substring("contact-".length()));
            return Optional.of(contactId);

        } catch (ApiException e) {
            log.warn("[TwilioRecDownload] Błąd Twilio API przy pobieraniu nazwy konferencji: " +
                     "conferenceSid={}, code={}, message={}", conferenceSid, e.getCode(), e.getMessage());
            return Optional.empty();
        } catch (IllegalArgumentException e) {
            log.warn("[TwilioRecDownload] Nie można sparsować contactId z nazwy konferencji: " +
                     "conferenceSid={}, error={}", conferenceSid, e.getMessage());
            return Optional.empty();
        } catch (Exception e) {
            log.error("[TwilioRecDownload] Nie udało się ustalić kontaktu konferencji: conferenceSid={}, " +
                      "tenantId={}, error={}", conferenceSid, tenantId, e.getMessage(), e);
            return Optional.empty();
        }
    }

    private Conference fetchConference(String conferenceSid, UUID tenantId) {
        // A configuration read error propagates: no silent switch to the platform account.
        Optional<TwilioRestClient> tenantClient = twilioMediaAccess.tenantRestClient(tenantId);
        if (tenantClient.isPresent()) {
            try {
                return Conference.fetcher(conferenceSid).fetch(tenantClient.get());
            } catch (TwilioException e) {
                log.info("[TwilioRecDownload] Konferencji {} nie znaleziono na koncie tenanta {} ({}), " +
                         "sprawdzam konto platformy", conferenceSid, tenantId, e.getMessage());
            }
        }
        return Conference.fetcher(conferenceSid).fetch();
    }

    // =========================================================================
    // Metody wewnętrzne (package-private dla testów jednostkowych)
    // =========================================================================

    @Override
    public void downloadAndStoreSync(
            String twilioRecordingUrl,
            String recordingSid,
            UUID contactId,
            UUID tenantId) throws IOException, InterruptedException {

        // BE-314: a late callback must not bring the recording and transcript back to an anonymised contact. The
        // marker is checked before downloading and uploading; the writes below are conditional too, for an
        // anonymisation that comes in while the file is being downloaded, uploaded or transcribed.
        if (contactService.isContactAnonymized(contactId, tenantId)) {
            log.warn("[TwilioRecDownload] Kontakt zanonimizowany – nagranie pominięte: contactId={}, tenantId={}",
                    contactId, tenantId);
            return;
        }

        Path tempFile = null;
        try {
            // 1. Pobierz plik z Twilio do pliku tymczasowego (streaming, nie byte[])
            tempFile = downloadToTempFile(twilioRecordingUrl, recordingSid, tenantId);

            // 2. Zbuduj klucz S3 zgodny z konwencją: {tenantId}/{year}/{month}/{contactId}.mp3
            String s3Key = buildS3Key(tenantId, contactId);

            // 3. Uploaduj plik do S3/MinIO
            uploadToS3(s3Key, tempFile);

            // 4. Zapisz klucz S3 do tabeli contact (deleguje do RecordingService)
            if (!recordingService.saveRecordingUrlToContact(contactId, tenantId, s3Key)) {
                // Anonymised while downloading/uploading: no row points at the object, so it must not stay in S3.
                log.warn("[TwilioRecDownload] Kontakt zanonimizowany w trakcie pobierania – usuwam obiekt S3 "
                         + "i pomijam transkrypcję: contactId={}, s3Key={}", contactId, s3Key);
                recordingService.deleteOrphanedObject(contactId, s3Key);
                return;
            }

            log.info("[TwilioRecDownload] Nagranie zapisane w S3: contactId={}, s3Key={}, size={}B",
                    contactId, s3Key, Files.size(tempFile));

            // 5. Transkrypcja nagrania przez Whisper (voicebot) – opcjonalna, nie przerywa flow
            boolean anonymizedMeanwhile = transcribeAndStore(tempFile, contactId, tenantId);

            if (anonymizedMeanwhile) {
                // The recording_url was written before the anonymisation (which nulled it and, from its key list,
                // deletes the object); do not announce a recording that is gone. Deleting the key again is idempotent
                // and covers the narrow case of an anonymisation that listed its keys just before our write.
                recordingService.deleteOrphanedObject(contactId, s3Key);
                return;
            }
            recordingService.notifyRecordingReady(contactId, tenantId);

        } finally {
            // Zawsze czyść plik tymczasowy
            if (tempFile != null) {
                try {
                    Files.deleteIfExists(tempFile);
                } catch (IOException delEx) {
                    log.warn("[TwilioRecDownload] Nie udało się usunąć pliku tymczasowego {}: {}",
                            tempFile, delEx.getMessage());
                }
            }
        }
    }

    /**
     * Transcribes the recording (Whisper) and stores the transcript; best-effort, a failure never aborts the flow.
     *
     * @return true when the transcript was rejected because the contact was anonymised in the meantime (the
     *         transcription takes up to 60 s), so the caller must not announce the recording
     */
    private boolean transcribeAndStore(Path audioFile, UUID contactId, UUID tenantId) {
        try {
            if (voicebotClient.isEmpty()) {
                log.debug("[TwilioRecDownload] Voicebot wyłączony (voicebot.enabled=false) – transkrypcja pominięta: contactId={}",
                        contactId);
                return false;
            }
            Optional<VoicebotClient.TranscribeResponse> transcriptOpt =
                    voicebotClient.get().transcribeFull(Files.readAllBytes(audioFile), "mp3");
            if (transcriptOpt.isEmpty()) {
                return false;
            }
            VoicebotClient.TranscribeResponse response = transcriptOpt.get();
            String transcript = response.transcript();
            if (transcript == null || transcript.isBlank()) {
                log.debug("[TwilioRecDownload] Pusty transkrypt – contact_transcription nie zaktualizowane: contactId={}",
                        contactId);
                return false;
            }
            // Conditional and atomic against anonymize_customer (BE-314).
            if (contactService.saveTranscription(contactId, tenantId, transcript, response.language())) {
                log.info("[TwilioRecDownload] Transkrypt zapisany w contact_transcription: " +
                         "contactId={}, language={}, length={}",
                        contactId, response.language(), transcript.length());
                return false;
            }
            log.warn("[TwilioRecDownload] Kontakt zanonimizowany w trakcie transkrypcji – "
                     + "transkrypt pominięty: contactId={}", contactId);
            return true;
        } catch (Exception e) {
            log.warn("[TwilioRecDownload] Transkrypcja nie powiodła się (nagranie w S3, contact_transcription puste): " +
                     "contactId={}, error={}", contactId, e.getMessage());
            // Nie przerywaj – nagranie jest już w S3
            return false;
        }
    }

    /**
     * Pobiera plik nagrania z Twilio do pliku tymczasowego.
     *
     * <p>Twilio wymaga Basic Auth: {@code Base64(AccountSid:AuthToken)}. URL pochodzi z webhooka, więc
     * {@link TwilioMediaAccess} dopuszcza tylko https do API Twilio w obrębie konta użytych credentials;
     * przekierowania nie są śledzone.
     * Plik jest streamowany przez {@link HttpResponse.BodyHandlers#ofInputStream()}
     * i kopiowany do pliku tymczasowego – nie trafia do pamięci heap.
     *
     * @param recordingUrl pełny URL nagrania (z .mp3)
     * @param recordingSid Recording SID (do nazwy pliku tymczasowego)
     * @return ścieżka do pobranego pliku tymczasowego
     * @throws IOException      przy błędzie sieci lub I/O
     * @throws InterruptedException przy przerwaniu wątku
     * @throws IllegalStateException gdy URL nie wskazuje na Twilio lub Twilio odpowie statusem != 200
     */
    private Path downloadToTempFile(String recordingUrl, String recordingSid, UUID tenantId)
            throws IOException, InterruptedException {

        TwilioMediaAccess.AuthorizedRequest authorized = twilioMediaAccess.authorize(recordingUrl, tenantId);

        HttpRequest request = HttpRequest.newBuilder()
                .uri(authorized.uri())
                .header("Authorization", authorized.authorization())
                .timeout(HTTP_READ_TIMEOUT)
                .GET()
                .build();

        log.debug("[TwilioRecDownload] HTTP GET {}", recordingUrl);

        HttpResponse<InputStream> response = httpClient.send(
                request,
                HttpResponse.BodyHandlers.ofInputStream()
        );

        if (response.statusCode() != 200) {
            throw new IllegalStateException(
                    "Twilio zwrócił HTTP " + response.statusCode() +
                    " dla RecordingSid=" + recordingSid +
                    ", URL=" + recordingUrl
            );
        }

        // Stwórz plik tymczasowy z czytelną nazwą dla debugowania
        Path tempFile = Files.createTempFile("twilio_rec_" + recordingSid + "_", ".mp3");

        try (InputStream bodyStream = response.body()) {
            long copied = Files.copy(bodyStream, tempFile, StandardCopyOption.REPLACE_EXISTING);
            log.debug("[TwilioRecDownload] Pobrano {}B z Twilio do pliku tymczasowego: {}",
                    copied, tempFile.getFileName());
        }

        return tempFile;
    }

    /**
     * Uploaduje plik z dysku do S3/MinIO z content-type audio/mpeg.
     *
     * <p>Używa {@link RequestBody#fromFile(Path)} zamiast {@code fromInputStream} –
     * AWS SDK v2 wymaga {@code Content-Length} w żądaniu PUT, który jest znany
     * dopiero po zapisaniu do pliku tymczasowego.
     *
     * @param s3Key    klucz obiektu w S3 (np. recordings/{tenantId}/{contactId}/{sid}.mp3)
     * @param filePath ścieżka do pliku lokalnego
     * @throws S3Exception przy błędzie po stronie S3/MinIO
     */
    private void uploadToS3(String s3Key, Path filePath) {
        try {
            PutObjectRequest putRequest = PutObjectRequest.builder()
                    .bucket(s3Properties.getBucket())
                    .key(s3Key)
                    .contentType("audio/mpeg")
                    .build();

            s3Client.putObject(putRequest, RequestBody.fromFile(filePath));

            log.debug("[TwilioRecDownload] Upload S3 zakończony: key={}", s3Key);

        } catch (S3Exception e) {
            log.error("[TwilioRecDownload] Błąd uploadu do S3: key={}, error={}", s3Key, e.getMessage(), e);
            throw new RecordingException("Upload nagrania Twilio do S3 nie powiódł się: " + s3Key, e);
        }
    }

    @Override
    public String buildS3Key(UUID tenantId, UUID contactId) {
        return recordingService.buildS3Key(tenantId, contactId, null);
    }
}
