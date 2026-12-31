package com.contactcenter.domain.campaign;

import com.contactcenter.security.PhoneMasking;
import com.contactcenter.domain.aftercontact.MobileAfterContactService;
import com.contactcenter.domain.telephony.CallEvent;
import com.contactcenter.domain.user.AppUser;
import com.contactcenter.domain.user.UserService;
import com.contactcenter.domain.telephony.TelephonyAdapter;
import com.contactcenter.infrastructure.config.RabbitMQConfig;
import com.contactcenter.security.TenantContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCallback;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Implementacja {@link DialerCallbackHandler}.
 */
@Slf4j
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(name = "dialer.enabled", havingValue = "true", matchIfMissing = true)
class DialerCallbackHandlerImpl implements DialerCallbackHandler {

    // Wartości domyślne gdy kampania nie jest dostępna
    static final int DEFAULT_MAX_ATTEMPTS = 3;
    static final int DEFAULT_RETRY_DELAY_MINUTES = 60;

    private final ScheduledCallbackRepository scheduledCallbackRepository;
    private final CampaignRepository campaignRepository;
    private final StringRedisTemplate redisTemplate;
    private final JdbcTemplate jdbcTemplate;
    private final TelephonyAdapter telephonyAdapter;
    private final UserService userService;
    /** BE-359: schedules the automatic return of an agent whose call was dialled to the PHONE. */
    private final MobileAfterContactService mobileAfterContact;

    @org.springframework.beans.factory.annotation.Value("${dialer.callback-executor.max-agent-retries:3}")
    private int maxCallbackAgentRetries = 3;

    // =========================================================================
    // RabbitMQ listener – zakończenie połączenia kampanijnego (call.hangup)
    // =========================================================================

    /**
     * Nasłuchuje na zdarzenia zakończenia połączenia telefonicznego ({@code call.hangup}).
     *
     * <p>Gdy Twilio wysyła StatusCallback ze statusem {@code completed}, {@code TwilioTelephonyAdapter}
     * publikuje event {@code CALL_HANGUP} na {@code cc.events}. Ten listener odbiera go i sprawdza
     * czy połączenie było inicjowane przez dialer (klucz Redis {@code dialer:call:{callSid}}).
     * Jeśli tak – oznacza rekord {@code campaign_contact} jako {@code COMPLETED}
     * i zwalnia zasoby Redis (blokada agenta, stan połączenia, timeout).
     *
     * <p>Dla połączeń nieznanych dialerowi (np. inbound lub outbound bez kampanii) –
     * klucz Redis nie istnieje i event jest ignorowany bez skutków ubocznych.
     *
     * <p>Format klucza Redis {@code dialer:call:{callSid}}:
     * {@code {campaignContactId},{campaignId},{agentId},{tenantId}} (CSV, TTL 60s).
     *
     * <p>Używamy dedykowanej kolejki {@code cc.queue.dialer-hangup} aby uniknąć
     * consumer competition z {@code RabbitToWebSocketRelay} (kolejka {@code cc.queue.ws-relay-calls}).
     */
    @RabbitListener(queues = RabbitMQConfig.QUEUE_DIALER_HANGUP)
    public void onCallHangup(CallEvent callEvent) {
        String callSid = callEvent.getCallId();
        log.debug("[DialerHandler] call.hangup odebrano: callSid={}, tenant={}, agentId={}",
                callSid, callEvent.getTenantId(), callEvent.getAgentId());

        if (callSid == null) {
            log.warn("[DialerHandler] call.hangup bez callSid – pomijam");
            return;
        }

        // Sprawdź czy to było połączenie dialera
        String callKey = "dialer:call:" + callSid;
        String callState = redisTemplate.opsForValue().get(callKey);

        if (callState == null) {
            // Nie jest to połączenie dialera (inbound lub outbound bez kampanii) – ignoruj
            log.debug("[DialerHandler] call.hangup: brak wpisu Redis dla callSid={} – nie jest połączeniem dialera, pomijam",
                    callSid);
            return;
        }

        // Format: campaignContactId,campaignId,agentId,tenantId
        String[] parts = callState.split(",");
        if (parts.length != 4) {
            log.error("[DialerHandler] call.hangup: nieprawidłowy format stanu Redis dla callSid={}: '{}'",
                    callSid, callState);
            redisTemplate.delete(callKey);
            return;
        }

        UUID recordId;
        UUID campaignId;
        UUID agentId;
        UUID tenantId;
        try {
            recordId   = UUID.fromString(parts[0]);
            campaignId = UUID.fromString(parts[1]);
            agentId    = UUID.fromString(parts[2]);
            tenantId   = UUID.fromString(parts[3]);
        } catch (IllegalArgumentException e) {
            log.error("[DialerHandler] call.hangup: błąd parsowania UUID ze stanu Redis dla callSid={}: {}",
                    callSid, e.getMessage());
            redisTemplate.delete(callKey);
            return;
        }

        log.info("[DialerHandler] Kończę połączenie kampanijne: callSid={}, rekord={}, kampania={}, agent={}, tenant={}, outcome={}",
                callSid, recordId, campaignId, agentId, tenantId, callEvent.getCallOutcome());

        TenantContext.setTenantId(tenantId);
        TenantContext.setUserId(agentId);
        try {
            String outcome = callEvent.getCallOutcome();
            if (isNoAnswerOutcome(outcome)) {
                // Brak odpowiedzi lub zajętość – odczytaj parametry kampanii i zaplanuj ponowną próbę
                Campaign campaign = loadCampaignOrNull(campaignId, tenantId);
                int maxAttempts = campaign != null ? campaign.getMaxAttempts() : DEFAULT_MAX_ATTEMPTS;
                int retryDelayMinutes = campaign != null ? campaign.getRetryDelayMinutes() : DEFAULT_RETRY_DELAY_MINUTES;
                handleNoAnswer(callSid, tenantId, campaignId, recordId, agentId, maxAttempts, retryDelayMinutes,
                        callEvent.getContactId());
            } else {
                // completed, canceled, failed, null → zakończ jako COMPLETED (BE-266: tylko rekord tego połączenia)
                updateCampaignContactAfterHangup(recordId, campaignId, tenantId, "COMPLETED", null,
                        agentId, callEvent.getContactId());
                log.info("[DialerHandler] Rekord kampanijny {} → COMPLETED po hangup (outcome={}, callSid={})",
                        recordId, outcome, callSid);
            }
        } catch (Exception e) {
            log.error("[DialerHandler] Błąd aktualizacji rekordu kampanijnego {} po hangup (callSid={}): {}",
                    recordId, callSid, e.getMessage(), e);
        } finally {
            // Zwolnij zasoby Redis zawsze – niezależnie od sukcesu lub wyjątku w try.
            // cleanupRedisKeys jest idempotentne, więc podwójne wywołanie (np. z handleNoAnswer) jest bezpieczne.
            cleanupRedisKeys(callSid, agentId);
            TenantContext.clear();
        }
    }

    // =========================================================================
    // Scheduled – wykrywanie wygasłych ring timeout
    // =========================================================================

    /**
     * Co kilka sekund sprawdza połączenia dialera, którym wygasł ring timeout.
     *
     * <p>Logika: jeśli {@code dialer:call:{callSid}} istnieje, ale {@code dialer:timeout:{callSid}}
     * już nie → TTL timeout wygasł → klient nie odebrał → rozłącz i oznacz NO_ANSWER.
     *
     * <p>Atomowość: używa {@code GETDEL} (pobierz i usuń atomicznie) na kluczu {@code dialer:call},
     * co gwarantuje że tylko jeden wywołujący (ten job lub {@code onCallHangup}) przetworzy zdarzenie.
     */
    @SchedulerLock(name = "DialerCallbackHandlerImpl_checkRingTimeouts",
            lockAtMostFor = "${shedlock.ring-timeout.at-most-for:PT30S}",
            lockAtLeastFor = "${shedlock.ring-timeout.at-least-for:PT4S}")
    @Scheduled(fixedDelayString = "${dialer.ring-timeout-check-interval-ms:5000}")
    public void checkRingTimeouts() {
        // SCAN zamiast KEYS – nieblokujące, bezpieczne przy dużej liczbie kluczy
        ScanOptions scanOptions = ScanOptions.scanOptions()
                .match("dialer:call:*")
                .count(200)
                .build();

        List<String> callKeys = new ArrayList<>();
        try (var cursor = redisTemplate.scan(scanOptions)) {
            cursor.forEachRemaining(callKeys::add);
        }

        if (callKeys.isEmpty()) {
            return;
        }

        log.debug("[DialerHandler] checkRingTimeouts: sprawdzam {} aktywnych połączeń", callKeys.size());

        for (String callKey : callKeys) {
            String callSid = callKey.substring("dialer:call:".length());
            String timeoutKey = "dialer:timeout:" + callSid;

            // Jeśli timeout klucz wciąż istnieje – czas jeszcze nie upłynął, pomijamy
            if (Boolean.TRUE.equals(redisTemplate.hasKey(timeoutKey))) {
                continue;
            }

            // Jeśli klient odebrał – timeout key usunięto celowo, ale to nie jest ring timeout
            String answeredKey = "dialer:answered:" + callSid;
            if (Boolean.TRUE.equals(redisTemplate.hasKey(answeredKey))) {
                log.debug("[DialerHandler] checkRingTimeouts: callSid={} – klient odebrał, pomijam", callSid);
                continue;
            }

            // Atomowe GETDEL – zwraca wartość i usuwa klucz; jeśli null → onCallHangup był pierwszy
            String callState = redisTemplate.opsForValue().getAndDelete(callKey);
            if (callState == null) {
                continue; // inny wątek (onCallHangup) już przetworzył to połączenie
            }

            // Format: recordId,campaignId,agentId,tenantId
            String[] parts = callState.split(",");
            if (parts.length != 4) {
                log.warn("[DialerHandler] checkRingTimeouts: nieprawidłowy format stanu Redis dla callSid={}: '{}'",
                        callSid, callState);
                continue;
            }

            UUID recordId;
            UUID campaignId;
            UUID agentId;
            UUID tenantId;
            try {
                recordId   = UUID.fromString(parts[0]);
                campaignId = UUID.fromString(parts[1]);
                agentId    = UUID.fromString(parts[2]);
                tenantId   = UUID.fromString(parts[3]);
            } catch (IllegalArgumentException e) {
                log.error("[DialerHandler] checkRingTimeouts: błąd parsowania UUID dla callSid={}: {}",
                        callSid, e.getMessage());
                continue;
            }

            log.info("[DialerHandler] Ring timeout wygasł – rozłączam: callSid={}, kontakt={}, kampania={}, agent={}",
                    callSid, recordId, campaignId, agentId);

            TenantContext.setTenantId(tenantId);
            TenantContext.setUserId(agentId);
            try {
                // Rozłącz aktywne połączenie Twilio
                try {
                    telephonyAdapter.hangupCall(callSid);
                    log.debug("[DialerHandler] Połączenie {} rozłączone przez ring timeout", callSid);
                } catch (Exception e) {
                    log.warn("[DialerHandler] Błąd hangup dla callSid={}: {} – kontynuuję aktualizację statusu",
                            callSid, e.getMessage());
                }

                // Oznacz NO_ANSWER w bazie – z parametrami kampanii
                Campaign campaign = loadCampaignOrNull(campaignId, tenantId);
                int maxAttempts       = campaign != null ? campaign.getMaxAttempts()       : DEFAULT_MAX_ATTEMPTS;
                int retryDelayMinutes = campaign != null ? campaign.getRetryDelayMinutes() : DEFAULT_RETRY_DELAY_MINUTES;

                handleNoAnswer(callSid, tenantId, campaignId, recordId, agentId, maxAttempts, retryDelayMinutes);

            } catch (Exception e) {
                log.error("[DialerHandler] checkRingTimeouts: błąd dla callSid={}: {}", callSid, e.getMessage(), e);
            } finally {
                TenantContext.clear();
            }
        }
    }

    // =========================================================================
    // Obsługa braku odpowiedzi (NO_ANSWER)
    // =========================================================================

    /**
     * Obsługuje brak odpowiedzi po timeout 30 sekund.
     *
     * <p>Aktualizuje rekord campaign_contact:
     * <ul>
     *   <li>status → {@code NO_ANSWER}, next_attempt_at → NOW() + retryDelayMinutes
     *       (jeśli attempt_count &lt; max_attempts)</li>
     *   <li>status → {@code NOT_REACHED}, next_attempt_at → null
     *       (jeśli wyczerpano próby — rekord finalny, nie wraca do kolejki)</li>
     * </ul>
     *
     * <p>Czyści klucze Redis: {@code dialer:call:{callSid}}, {@code dialer:timeout:{callSid}},
     * {@code dialer:agent:{agentId}}.
     *
     * @param callSid           identyfikator sesji połączenia
     * @param tenantId          UUID tenanta
     * @param campaignId        UUID kampanii
     * @param recordId          UUID rekordu campaign_contact
     * @param agentId           UUID agenta (do zwolnienia blokady)
     * @param maxAttempts       maksymalna liczba prób dla kampanii
     * @param retryDelayMinutes opóźnienie przed kolejną próbą w minutach (z konfiguracji kampanii)
     */
    @Transactional
    public void handleNoAnswer(String callSid, UUID tenantId, UUID campaignId,
                               UUID recordId, UUID agentId, int maxAttempts, int retryDelayMinutes) {
        handleNoAnswer(callSid, tenantId, campaignId, recordId, agentId, maxAttempts, retryDelayMinutes, null);
    }

    /**
     * @param contactId contact of THIS call when known (hangup webhook); {@code null} on the ring-timeout path. It lets
     *                  the status rule recognise a record released as "may have been placed" (see
     *                  {@link #updateCampaignContactAfterHangup}).
     */
    @Transactional
    public void handleNoAnswer(String callSid, UUID tenantId, UUID campaignId,
                               UUID recordId, UUID agentId, int maxAttempts, int retryDelayMinutes,
                               UUID contactId) {
        log.info("[DialerHandler] NO_ANSWER: callSid={}, kontakt={}, kampania={}", callSid, recordId, campaignId);

        // Sprawdź czy to był callback attempt (zainicjowany przez ScheduledCallbackExecutor)
        boolean isCallbackAttempt = Boolean.TRUE.equals(
                redisTemplate.hasKey("dialer:callback-attempt:" + callSid));

        if (isCallbackAttempt) {
            // Callback attempt: zaplanuj kolejną próbę BEZ sprawdzania attempt_count
            Instant nextAttempt = Instant.now().plus(retryDelayMinutes, ChronoUnit.MINUTES);
            updateCampaignContactAfterHangup(recordId, campaignId, tenantId, "NO_ANSWER", nextAttempt,
                    agentId, contactId);
            redisTemplate.delete("dialer:callback-attempt:" + callSid);
            log.info("[DialerHandler] Kontakt {} – NO_ANSWER po callback attempt, next_attempt_at={} (+{}min), callSid={}",
                    recordId, nextAttempt, retryDelayMinutes, callSid);
        } else {
            // Normalny flow dialera: odczyt attempt_count i decyzja o dalszych próbach
            int attemptCount = getCurrentAttemptCount(recordId, campaignId, tenantId);

            if (attemptCount >= maxAttempts) {
                // Wyczerpano próby – rekord finalny (niedodzwoniony)
                updateCampaignContactAfterHangup(recordId, campaignId, tenantId, "NOT_REACHED", null,
                        agentId, contactId);
                log.info("[DialerHandler] Kontakt {} wyczerpał próby ({}/{}), status=NOT_REACHED",
                        recordId, attemptCount, maxAttempts);
            } else {
                // Zaplanuj kolejną próbę wg konfiguracji kampanii
                Instant nextAttempt = Instant.now().plus(retryDelayMinutes, ChronoUnit.MINUTES);
                updateCampaignContactAfterHangup(recordId, campaignId, tenantId, "NO_ANSWER", nextAttempt,
                    agentId, contactId);
                log.info("[DialerHandler] Kontakt {} – NO_ANSWER, próba {}/{}, next_attempt_at={} (+{}min)",
                        recordId, attemptCount, maxAttempts, nextAttempt, retryDelayMinutes);
            }
        }

        // Zwolnij zasoby Redis
        cleanupRedisKeys(callSid, agentId);
    }

    // =========================================================================
    // Obsługa odebrania połączenia (ANSWERED)
    // =========================================================================

    /**
     * Obsługuje odebranie połączenia przez klienta.
     *
     * <p>Aktualizuje status rekordu campaign_contact na CONNECTED.
     * Połączenie powinno być już zbridgowane z agentem przez TelephonyAdapter
     * (realizowane przez webhook obsługi połączeń).
     *
     * @param callSid    identyfikator sesji połączenia
     * @param tenantId   UUID tenanta
     * @param campaignId UUID kampanii
     * @param recordId   UUID rekordu campaign_contact
     * @param agentId    UUID agenta
     */
    @Transactional
    public void handleAnswered(String callSid, UUID tenantId, UUID campaignId,
                               UUID recordId, UUID agentId) {
        log.info("[DialerHandler] ANSWERED: callSid={}, kontakt={}, kampania={}, agent={}",
                callSid, recordId, campaignId, agentId);

        updateCampaignContact(recordId, campaignId, tenantId, "CONNECTED", null, null);

        // Timeout key już nie jest potrzebny (połączenie odebrane)
        redisTemplate.delete("dialer:timeout:" + callSid);
        // Ustaw flagę "answered" – checkRingTimeouts() rozróżnia wygasły timeout od celowego usunięcia klucza
        redisTemplate.opsForValue().set(
            "dialer:answered:" + callSid, "1", java.time.Duration.ofMinutes(60));

        log.info("[DialerHandler] Kontakt {} → CONNECTED, agent={}", recordId, agentId);
    }

    // =========================================================================
    // Obsługa dyspozycji CALLBACK
    // =========================================================================

    /**
     * Tworzy zaplanowane oddzwonienie po dyspozycji agenta CALLBACK.
     *
     * <p>Aktualizuje status rekordu campaign_contact na CALLBACK
     * i tworzy nowy rekord {@link ScheduledCallback} z podaną datą i godziną.
     *
     * @param tenantId          UUID tenanta
     * @param campaignId        UUID kampanii
     * @param recordId          UUID rekordu campaign_contact
     * @param agentId           UUID agenta ustawiającego dyspozycję
     * @param phone             numer telefonu do oddzwonienia
     * @param firstName         imię klienta (może być null)
     * @param lastName          nazwisko klienta (może być null)
     * @param scheduledAt       zaplanowany moment oddzwonienia
     * @param notes             notatka agenta (może być null)
     * @return utworzony rekord ScheduledCallback
     */
    @Transactional
    @Override
    public ScheduledCallback handleCallbackDisposition(UUID tenantId, UUID campaignId,
                                                        UUID recordId, UUID agentId,
                                                        String phone, String firstName, String lastName,
                                                        Instant scheduledAt, String notes) {
        log.info("[DialerHandler] CALLBACK disposition: kontakt={}, kampania={}, scheduledAt={}, agent={}",
                recordId, campaignId, scheduledAt, agentId);

        // Nie ustawiamy TenantContext ani nie czyścimy – metoda jest wywoływana z HTTP path
        // gdzie TenantFilter już zarządza cyklem życia kontekstu. Dostęp do tenantId przez
        // jawny parametr, nie przez ThreadLocal.

        // Oznacz kontakt jako CALLBACK – rekord aktywny, czeka na oddzwonienie
        updateCampaignContact(recordId, campaignId, tenantId, "CALLBACK", scheduledAt, "CALLBACK");

        // Utwórz rekord scheduled_callback z powiązaniem do rekordu kampanijnego
        ScheduledCallback callback = ScheduledCallback.builder()
                .tenantId(tenantId)
                .campaignId(campaignId)
                .campaignContactRecordId(recordId)
                .agentId(agentId)
                .phone(phone)
                .firstName(firstName)
                .lastName(lastName)
                .scheduledAt(scheduledAt)
                .notes(notes)
                .status("PENDING")
                .build();

        ScheduledCallback saved = scheduledCallbackRepository.save(callback);

        log.info("[DialerHandler] Callback zaplanowany: callbackId={}, phone={}, scheduledAt={}, tenant={}",
                saved.getCallbackId(), PhoneMasking.mask(phone), scheduledAt, tenantId);

        return saved;
    }

    // =========================================================================
    // Obsługa zakończenia kampanijnego połączenia z dyspozycją ogólną
    // =========================================================================

    /**
     * Obsługuje zakończenie połączenia kampanijnego z dyspozycją agenta.
     *
     * <p>Aktualizuje status rekordu na COMPLETED i zapisuje kod dyspozycji.
     * Jeśli dyspozycja to CALLBACK – użyj metody {@link #handleCallbackDisposition}.
     *
     * @param tenantId       UUID tenanta
     * @param campaignId     UUID kampanii
     * @param recordId       UUID rekordu campaign_contact
     * @param agentId        UUID agenta
     * @param dispositionCode kod dyspozycji (np. SALE, DECLINED, CALLBACK)
     * @param callSid        identyfikator sesji połączenia (do czyszczenia Redis)
     */
    @Transactional
    public void handleCompleted(UUID tenantId, UUID campaignId, UUID recordId,
                                UUID agentId, String dispositionCode, String callSid) {
        log.info("[DialerHandler] COMPLETED: kontakt={}, kampania={}, dyspozycja={}, agent={}",
                recordId, campaignId, dispositionCode, agentId);

        updateCampaignContact(recordId, campaignId, tenantId, "COMPLETED", null, dispositionCode);
        cleanupRedisKeys(callSid, agentId);

        log.info("[DialerHandler] Kontakt {} → COMPLETED, dyspozycja={}", recordId, dispositionCode);
    }

    // =========================================================================
    // BE-416: przerwanie polaczenia kampanii bez celu dzwonienia agenta
    // =========================================================================

    /**
     * {@inheritDoc}
     *
     * <p>Status: {@code NO_ANSWER} (the state the dialer re-picks: {@code status IN (PENDING, NO_ANSWER)} and
     * {@code next_attempt_at <= NOW()}), {@code next_attempt_at = NOW() + retryDelayMinutes} of the campaign (the normal
     * delay: the cause may be transient, e.g. the phone is coming back). NEVER {@code NOT_REACHED}, because no attempt
     * is consumed: {@code attempt_count} is decremented by the claim's increment (floor 0), except for a callback
     * attempt, which never incremented it. Only a record still {@code DIALING}/{@code CONNECTED} of THIS agent is
     * touched, so a re-claim by a newer dial or a final status is left alone.
     */
    @Transactional
    @Override
    public boolean releaseCallAbortedWithoutAgentTarget(String callSid) {
        if (callSid == null) {
            return false;
        }
        // GET -> conditional UPDATE -> DEL (not GETDEL + restore): the state stays visible to a concurrent hangup /
        // ring-timeout job until the record is settled, so nothing sees "not a campaign call" in a restore window and a
        // failed UPDATE needs no compensation (the OrphanedDialingReaper never counts an attempt for a transient
        // error). Two winners are harmless: the UPDATE is conditional on status / agent, the loser gets rows == 0.
        // BE-433: a scheduled callback goes back to the list; its campaign record (if any) waits for it
        CallbackRequeue callback = requeueCallback(callSid);
        String callState = redisTemplate.opsForValue().get("dialer:call:" + callSid);
        if (callState == null) {
            return callback != null;
        }
        String[] parts = callState.split(",");
        UUID recordId;
        UUID campaignId;
        UUID agentId;
        UUID tenantId;
        try {
            if (parts.length != 4) {
                throw new IllegalArgumentException("format");
            }
            recordId = UUID.fromString(parts[0]);
            campaignId = UUID.fromString(parts[1]);
            agentId = UUID.fromString(parts[2]);
            tenantId = UUID.fromString(parts[3]);
        } catch (IllegalArgumentException e) {
            log.error("[DialerHandler] Przerwanie bez celu dzwonienia: nieprawidłowy stan Redis dla callSid={}", callSid);
            return false;
        }
        int rows;
        boolean callbackAttempt;
        try {
            callbackAttempt = Boolean.TRUE.equals(redisTemplate.hasKey("dialer:callback-attempt:" + callSid));
            Campaign campaign = loadCampaignOrNull(campaignId, tenantId);
            int retryDelayMinutes = campaign != null ? campaign.getRetryDelayMinutes() : DEFAULT_RETRY_DELAY_MINUTES;

            setTenantContextInJdbc(tenantId);
            String recordStatus = callback != null && callback.pending() ? "CALLBACK" : "NO_ANSWER";
            rows = jdbcTemplate.update(
                    """
                    UPDATE campaign_contact
                    SET status = ?,
                        attempt_count = CASE WHEN ? THEN attempt_count ELSE GREATEST(attempt_count - 1, 0) END,
                        next_attempt_at = NOW() + (? * INTERVAL '1 minute'),
                        dialing_agent_id = NULL,
                        updated_at = NOW()
                    WHERE record_id = ?::uuid
                      AND campaign_id = ?::uuid
                      AND tenant_id = ?::uuid
                      AND status IN ('DIALING', 'CONNECTED')
                      AND (dialing_agent_id IS NULL OR dialing_agent_id = ?::uuid)
                    """,
                    recordStatus, callbackAttempt, retryDelayMinutes, recordId.toString(), campaignId.toString(),
                    tenantId.toString(), agentId.toString());
        } catch (RuntimeException e) {
            // nothing was claimed: the call state is untouched and the next pass / the reaper sees the record as before
            throw e;
        }
        log.info("[DialerHandler] Połączenie kampanii przerwane bez celu dzwonienia agenta: rekord={}, kampania={}, "
                + "agent={}, rows={}, próba zwrócona={}", recordId, campaignId, agentId, rows, !callbackAttempt);

        // call state released; deliberately NOT cleanupRedisKeys (that moves the agent to AFTER_CONTACT)
        redisTemplate.delete("dialer:call:" + callSid);
        redisTemplate.delete("dialer:timeout:" + callSid);
        redisTemplate.delete("dialer:callback-attempt:" + callSid);
        redisTemplate.delete("dialer:answered:" + callSid);
        // The agent lock value is the constant "locked" (it does not name the call), so ownership is proven by the
        // UPDATE: only when THIS call's record was still ours (rows > 0) is the reservation ours to release. With
        // rows == 0 the record was settled by someone else and the agent may already hold a newer call's lock.
        if (rows > 0 && !new UUID(0L, 0L).equals(agentId)) {
            redisTemplate.delete("dialer:agent:" + agentId);
        }
        // nothing to release: the record was already closed / re-claimed by someone else
        return rows > 0;
    }

    /** {@code pending} = the callback is back on the list; {@code false} = the retry limit is used up (FAILED). */
    private record CallbackRequeue(boolean pending) { }

    private static void afterCommit(Runnable action) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            action.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                action.run();
            }
        });
    }

    /**
     * BE-433: nobody took the call of a scheduled callback. It goes back to PENDING after the usual retry delay, at most
     * {@code maxAgentRetries} times (counted in Redis), then FAILED.
     *
     * @return {@code null} when the call is not a callback or its row is not one to move
     */
    private CallbackRequeue requeueCallback(String callSid) {
        String key = DialerAgentLegs.callbackKey(callSid);
        String value = redisTemplate.opsForValue().get(key);
        if (value == null) {
            return null;
        }
        String[] parts = value.split(",");
        UUID callbackId = UUID.fromString(parts[0]);
        UUID tenantId = UUID.fromString(parts[1]);
        int delay = DEFAULT_RETRY_DELAY_MINUTES;
        if (parts.length > 2) {
            Campaign campaign = loadCampaignOrNull(UUID.fromString(parts[2]), tenantId);
            if (campaign != null) {
                delay = campaign.getRetryDelayMinutes();
            }
        }
        String retriesKey = "dialer:callback-agent-retries:" + callbackId;
        String used = redisTemplate.opsForValue().get(retriesKey);
        boolean requeue = (used == null ? 0 : Integer.parseInt(used)) < maxCallbackAgentRetries;

        setTenantContextInJdbc(tenantId);
        int rows = jdbcTemplate.update(
                """
                UPDATE scheduled_callback
                SET status = ?,
                    scheduled_at = CASE WHEN ? THEN NOW() + (? * INTERVAL '1 minute') ELSE scheduled_at END,
                    updated_at = NOW()
                WHERE callback_id = ?::uuid AND tenant_id = ?::uuid AND status IN ('PROCESSING', 'COMPLETED')
                """,
                requeue ? "PENDING" : "FAILED", requeue, delay, callbackId.toString(), tenantId.toString());
        // Redis only after the commit: a rolled back update must find the reference again on the retry
        boolean counted = requeue && rows > 0;
        afterCommit(() -> {
            redisTemplate.delete(key);
            if (counted) {
                redisTemplate.opsForValue().increment(retriesKey);
                redisTemplate.expire(retriesKey, java.time.Duration.ofDays(7));
            }
        });
        if (rows == 0) {
            return null;
        }
        log.info("[DialerHandler] Oddzwonienia nie przejął żaden agent: callbackId={}, tenant={}, wraca na listę={}",
                callbackId, tenantId, requeue);
        return new CallbackRequeue(requeue);
    }

    // =========================================================================
    // Pomocnicze – baza danych
    // =========================================================================

    /**
     * Aktualizuje status rekordu campaign_contact.
     *
     * @param recordId        UUID rekordu
     * @param campaignId      UUID kampanii (klucz partycji)
     * @param tenantId        UUID tenanta
     * @param newStatus       nowy status
     * @param nextAttemptAt   czas kolejnej próby (null = bez planowania)
     * @param dispositionCode kod dyspozycji (null = bez zmiany)
     */
    private void updateCampaignContact(UUID recordId, UUID campaignId, UUID tenantId,
                                        String newStatus, Instant nextAttemptAt,
                                        String dispositionCode) {
        executeStatusUpdate(recordId, campaignId, tenantId, newStatus, nextAttemptAt, dispositionCode, null, null,
                false);
    }

    /**
     * BE-266: status update coming from the hangup / ring-timeout path of a dialer call. Unlike agent-driven updates
     * it only touches a record that still belongs to THIS call:
     * <ul>
     *   <li>{@code DIALING} / {@code CONNECTED} (in flight) - owned by this agent ({@code dialing_agent_id} NULL for
     *       callbacks) and not re-claimed since;</li>
     *   <li>{@code NO_ANSWER} / {@code NOT_REACHED} - ONLY when this call's contact is known: the record was released
     *       by the "call may have been placed" resolution and the late hangup of the real call may now say
     *       COMPLETED (desirable).</li>
     * </ul>
     * Everything else (COMPLETED, CALLBACK, ERROR, PENDING, ... i.e. final or agent-set states) is left alone.
     *
     * <p>Discriminator for "re-claimed by a newer dial" (no migration): every claim stamps
     * {@code last_attempt_at = NOW()}, and this call's contact is INSERTed after its own claim, so
     * {@code last_attempt_at <= contact.created_at} holds exactly while this call is the latest attempt of the record;
     * a newer claim makes {@code last_attempt_at} greater. Fail-safe in both branches: when the call's contact no
     * longer exists (hard delete by retention / GDPR) the subselect is NULL and nothing matches; only a NULL
     * {@code last_attempt_at} (legacy rows claimed before the column was stamped) is let through for in-flight
     * records, as there is nothing to compare. The release itself does not touch
     * {@code last_attempt_at}, so a released record still matches. When the contact is unknown the released states are
     * not matched at all (cannot prove the attempt) and an in-flight record is matched by agent ownership only.
     */
    private void updateCampaignContactAfterHangup(UUID recordId, UUID campaignId, UUID tenantId,
                                                   String newStatus, Instant nextAttemptAt,
                                                   UUID agentId, UUID contactId) {
        int rows = executeStatusUpdate(recordId, campaignId, tenantId, newStatus, nextAttemptAt, null,
                agentId, contactId, true);
        if (rows == 0) {
            log.info("[DialerHandler] Hangup: rekord {} (kampania {}) nie należy już do tego połączenia "
                    + "(stan końcowy lub ponowny claim) - bez zmiany", recordId, campaignId);
        }
    }

    private int executeStatusUpdate(UUID recordId, UUID campaignId, UUID tenantId,
                                    String newStatus, Instant nextAttemptAt, String dispositionCode,
                                    UUID agentId, UUID contactId, boolean guarded) {
        setTenantContextInJdbc(tenantId);

        StringBuilder sql = new StringBuilder("UPDATE campaign_contact SET status = ?, dialing_agent_id = NULL");
        List<Object> params = new ArrayList<>();
        params.add(newStatus);
        if (nextAttemptAt != null) {
            sql.append(", next_attempt_at = ?");
            params.add(java.sql.Timestamp.from(nextAttemptAt));
        }
        if (dispositionCode != null) {
            sql.append(", disposition_code = ?");
            params.add(dispositionCode);
        }
        if (guarded && nextAttemptAt == null) {
            // a final status set by the hangup must not keep a stale retry time (e.g. released NO_ANSWER -> COMPLETED)
            sql.append(", next_attempt_at = NULL");
        }
        sql.append(", updated_at = NOW() WHERE record_id = ?::uuid AND campaign_id = ?::uuid AND tenant_id = ?::uuid");
        params.add(recordId.toString());
        params.add(campaignId.toString());
        params.add(tenantId.toString());

        if (guarded) {
            if (contactId == null) {
                sql.append(" AND status IN ('DIALING', 'CONNECTED')"
                        + " AND (dialing_agent_id IS NULL OR dialing_agent_id = ?::uuid)");
                params.add(agentId.toString());
            } else {
                String callCreatedAt = "(SELECT c.created_at FROM contact c"
                        + " WHERE c.tenant_id = ?::uuid AND c.contact_id = ?::uuid)";
                sql.append(" AND ((status IN ('DIALING', 'CONNECTED')"
                        + " AND (dialing_agent_id IS NULL OR dialing_agent_id = ?::uuid)"
                        + " AND (last_attempt_at IS NULL OR last_attempt_at <= " + callCreatedAt + "))"
                        + " OR (status IN ('NO_ANSWER', 'NOT_REACHED') AND last_attempt_at <= " + callCreatedAt
                        + "))");
                params.add(agentId.toString());
                params.add(tenantId.toString());
                params.add(contactId.toString());
                params.add(tenantId.toString());
                params.add(contactId.toString());
            }
        }
        return jdbcTemplate.update(sql.toString(), params.toArray());
    }

    /**
     * Pobiera aktualny attempt_count rekordu campaign_contact.
     *
     * @param recordId   UUID rekordu
     * @param campaignId UUID kampanii
     * @param tenantId   UUID tenanta
     * @return attempt_count lub 0 gdy rekord nie istnieje
     */
    private int getCurrentAttemptCount(UUID recordId, UUID campaignId, UUID tenantId) {
        setTenantContextInJdbc(tenantId);

        try {
            Integer count = jdbcTemplate.queryForObject(
                    """
                    SELECT attempt_count FROM campaign_contact
                    WHERE record_id = ?::uuid
                      AND campaign_id = ?::uuid
                      AND tenant_id = ?::uuid
                    """,
                    Integer.class,
                    recordId.toString(),
                    campaignId.toString(),
                    tenantId.toString()
            );
            return count != null ? count : 0;
        } catch (Exception e) {
            log.warn("[DialerHandler] Nie można pobrać attempt_count dla rekordu {}: {}", recordId, e.getMessage());
            return 0;
        }
    }

    // =========================================================================
    // Pomocnicze – baza danych (kontekst RLS)
    // =========================================================================

    /**
     * Ustawia kontekst tenant RLS dla JdbcTemplate przez parametryzowane zapytanie.
     *
     * <p>Używa bindowania parametru zamiast string concatenation – eliminuje ryzyko
     * SQL injection i jest zgodne z konwencją projektu.
     *
     * @param tenantId UUID tenanta
     */
    private void setTenantContextInJdbc(UUID tenantId) {
        jdbcTemplate.execute("SELECT set_tenant_context(?::uuid)", (PreparedStatementCallback<Void>) ps -> { ps.setString(1, tenantId.toString()); ps.execute(); return null; });
    }

    // =========================================================================
    // Pomocnicze – Redis
    // =========================================================================

    /**
     * Czyści klucze Redis po zakończeniu połączenia dialera.
     *
     * @param callSid identyfikator sesji połączenia
     * @param agentId UUID agenta
     */
    private void cleanupRedisKeys(String callSid, UUID agentId) {
        if (callSid != null) {
            redisTemplate.delete("dialer:call:" + callSid);
            redisTemplate.delete("dialer:timeout:" + callSid);
            redisTemplate.delete("dialer:callback-attempt:" + callSid);
            redisTemplate.delete("dialer:answered:" + callSid);
        }
        if (agentId != null) {
            redisTemplate.delete("dialer:agent:" + agentId);
            // BE-433: ring-first call - the status of a phone agent follows the agent's LEG (answered: BUSY, then
            // AFTER_CONTACT once by MobileAfterContactService; not answered: BREAK or untouched), never this path
            if (callSid != null && Boolean.TRUE.equals(redisTemplate.hasKey(DialerAgentLegs.markerKey(callSid)))) {
                return;
            }
            // Ustaw AFTER_CONTACT – zapobiega ponownemu wydzwonieniu przez pollAvailableAgents()
            // zanim agent zapisze dyspozycję i ręcznie wróci do AVAILABLE.
            // Zmiana tylko z AVAILABLE/BUSY – nie nadpisuje BREAK/OFFLINE/INACTIVE.
            // CTE zachowuje semantykę UPDATE (warunek status IN AVAILABLE/BUSY, status_changed_at = NOW()),
            // a zwraca poprzedni status, tenant i zapisany status_changed_at potrzebne do eventu (BE-165).
            List<AfterContactTransition> transitions = jdbcTemplate.query(
                "WITH prev AS (SELECT user_id, status FROM app_user " +
                "              WHERE user_id = ?::uuid AND status IN ('AVAILABLE', 'BUSY') FOR UPDATE) " +
                "UPDATE app_user u SET status = 'AFTER_CONTACT', status_changed_at = NOW(), status_reason = NULL, updated_at = NOW() " +
                "FROM prev WHERE u.user_id = prev.user_id " +
                "RETURNING prev.status AS old_status, u.tenant_id AS tenant_id, u.status_changed_at AS since",
                (rs, i) -> new AfterContactTransition(
                        AppUser.UserStatus.valueOf(rs.getString("old_status")),
                        rs.getObject("tenant_id", UUID.class),
                        rs.getTimestamp("since").toInstant()),
                agentId.toString()
            );
            // 0 wierszy (już AFTER_CONTACT / BREAK / OFFLINE) → brak zmiany, brak eventu (BE-165/BE-166)
            for (AfterContactTransition t : transitions) {
                log.debug("[DialerHandler] Agent {} → AFTER_CONTACT (ACW po połączeniu kampanijnym)", agentId);
                // BE-204: Redis session first (best-effort, never throws) so it cannot block the event below
                userService.syncAgentSessionStatusAfterCommit(agentId, t.tenantId(), AppUser.UserStatus.AFTER_CONTACT);
                userService.publishStatusChangedAfterCommit(agentId, t.tenantId(), t.oldStatus(),
                        AppUser.UserStatus.AFTER_CONTACT, t.since());
                // BE-359: a call dialled to the agent's PHONE has no browser to end the ACW: schedule the return
                mobileAfterContact.onAfterContactStarted(t.tenantId(), agentId, callSid, t.since());
            }
        }
    }

    private record AfterContactTransition(AppUser.UserStatus oldStatus, UUID tenantId, Instant since) { }

    // =========================================================================
    // Pomocnicze – wynik połączenia
    // =========================================================================

    /**
     * Sprawdza czy wynik połączenia oznacza brak odpowiedzi lub zajętość.
     *
     * @param outcome wartość {@code callOutcome} z {@link CallEvent} (może być null)
     * @return true gdy outcome to "no-answer" lub "busy" (case-insensitive)
     */
    private boolean isNoAnswerOutcome(String outcome) {
        if (outcome == null) {
            return false;
        }
        String lower = outcome.toLowerCase();
        return "no-answer".equals(lower) || "busy".equals(lower);
    }

    /**
     * Wczytuje kampanię z repozytorium; zwraca null gdy kampania nie istnieje lub wystąpił błąd.
     *
     * <p>Defensywny fallback: brak kampanii nie może blokować przetwarzania hangup.
     *
     * @param campaignId UUID kampanii
     * @param tenantId   UUID tenanta
     * @return encja {@link Campaign} lub null
     */
    private Campaign loadCampaignOrNull(UUID campaignId, UUID tenantId) {
        try {
            return campaignRepository.findById(campaignId, tenantId).orElse(null);
        } catch (Exception e) {
            log.warn("[DialerHandler] Nie udało się wczytać kampanii {}: {} – używam wartości domyślnych",
                    campaignId, e.getMessage());
            return null;
        }
    }
}
