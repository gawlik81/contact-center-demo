package com.contactcenter.domain.campaign;

import com.contactcenter.domain.routing.AgentChannelEligibility;
import com.contactcenter.security.PhoneMasking;
import com.contactcenter.domain.user.AppUser;
import com.contactcenter.domain.tenant.Tenant;
import com.contactcenter.domain.user.UserService;
import com.contactcenter.domain.telephony.CallSession;
import com.contactcenter.domain.telephony.TelephonyAdapter;
import com.contactcenter.domain.tenant.TenantService;
import com.contactcenter.domain.tenant.TenantTwilioConfigService;
import com.contactcenter.infrastructure.lock.LockSkipMetrics;
import com.contactcenter.security.TenantContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Scheduler oddzwonień – cyklicznie inicjuje zaplanowane połączenia wychodzące.
 *
 * <p>Co {@code dialer.callback-executor.interval-ms} (domyślnie 60s) przechodzi przez
 * wszystkich aktywnych tenantów i dla każdego pobiera callbacki PENDING, których
 * {@code scheduled_at <= NOW()} (limit: {@code dialer.callback-executor.batch-size}).
 *
 * <p>Ochrona przed double-processing: przed wywołaniem adaptera telefonii wykonuje
 * atomowy UPDATE {@code WHERE status = 'PENDING'} ({@link ScheduledCallbackRepository#updateStatusIfPending}).
 * Jeśli UPDATE zwróci 0 (inny węzeł/wątek już przejął callback) → rekord jest pomijany.
 *
 * <p>Błąd telefonii przy pojedynczym callbacku nie przerywa pętli – callback
 * oznaczany jest statusem FAILED i logowany na poziomie ERROR, przetwarzanie
 * pozostałych callbacków w bieżącym cyklu kontynuuje.
 *
 * <p>Scheduler działa warunkowo – aktywny tylko gdy {@code dialer.enabled=true}
 * (domyślnie true). Wyłącz przez {@code DIALER_ENABLED=false} w ENV vars.
 *
 * <p>TenantContext: scheduler działa w wątku Spring Scheduling (brak kontekstu HTTP).
 * Dla każdego tenanta kontekst jest ustawiany jawnie przez {@link TenantContext#setTenantId}
 * i czyszczony w bloku {@code finally} – zgodnie z regułą multi-tenancy projektu.
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "dialer.enabled", havingValue = "true", matchIfMissing = true)
class ScheduledCallbackExecutor {

    private final TenantService tenantService;
    private final ScheduledCallbackRepository callbackRepository;
    private final TelephonyAdapter telephonyAdapter;
    private final UserService userService;
    private final TenantTwilioConfigService tenantTwilioConfigService;
    private final CampaignContactRepository campaignContactRepository;
    private final StringRedisTemplate redisTemplate;
    private final LockSkipMetrics lockSkipMetrics;
    private final ProgressiveDialerService progressiveDialerService;

    private AgentChannelEligibility channelEligibility;
    private DialerAgentLegs agentLegs;

    @org.springframework.beans.factory.annotation.Autowired
    void setMobileSupport(AgentChannelEligibility channelEligibility,
                          @org.springframework.context.annotation.Lazy DialerAgentLegs agentLegs) {
        this.channelEligibility = channelEligibility;
        this.agentLegs = agentLegs;
    }

    @Value("${dialer.callback-executor.batch-size:50}")
    private int batchSize;

    @Value("${telephony.outbound-number:+48000000000}")
    private String defaultOutboundNumber;

    // =========================================================================
    // Scheduler
    // =========================================================================

    /**
     * Główna metoda schedulera – wykonywana co {@code dialer.callback-executor.interval-ms}.
     *
     * <p>fixedDelay gwarantuje, że kolejny cykl rozpoczyna się dopiero po zakończeniu
     * poprzedniego (w odróżnieniu od fixedRate, które może nakładać cykle przy wolnej DB).
     */
    @SchedulerLock(name = "ScheduledCallbackExecutor_executeScheduledCallbacks",
            lockAtMostFor = "${shedlock.callback-executor.at-most-for:PT3M}",
            lockAtLeastFor = "${shedlock.callback-executor.at-least-for:PT48S}")
    @Scheduled(fixedDelayString = "${dialer.callback-executor.interval-ms:60000}")
    public void executeScheduledCallbacks() {
        log.debug("[CallbackExecutor] Rozpoczynam cykl oddzwonień");

        List<Tenant> activeTenants = tenantService.getActiveTenants();

        if (activeTenants.isEmpty()) {
            log.debug("[CallbackExecutor] Brak aktywnych tenantów – pomijam cykl");
            return;
        }

        log.debug("[CallbackExecutor] Przetwarzam {} aktywnych tenantów", activeTenants.size());

        for (Tenant tenant : activeTenants) {
            processCallbacksForTenant(tenant);
        }

        log.debug("[CallbackExecutor] Zakończono cykl oddzwonień");
    }

    // =========================================================================
    // Przetwarzanie per-tenant
    // =========================================================================

    /**
     * Przetwarza callbacki dla jednego tenanta.
     *
     * <p>Ustawia TenantContext dla bieżącego wątku schedulera i czyści go w bloku finally.
     *
     * @param tenant aktywny tenant
     */
    private void processCallbacksForTenant(Tenant tenant) {
        TenantContext.setTenantId(tenant.getId());
        try {
            List<ScheduledCallback> dueCallbacks =
                    callbackRepository.findDueCallbacks(tenant.getId(), batchSize);

            if (dueCallbacks.isEmpty()) {
                log.debug("[CallbackExecutor] Brak callbacków do realizacji (tenant={})", tenant.getId());
                return;
            }

            log.info("[CallbackExecutor] {} callbacków do realizacji (tenant={})",
                    dueCallbacks.size(), tenant.getId());

            for (ScheduledCallback callback : dueCallbacks) {
                processCallback(callback);
            }

        } catch (Exception e) {
            log.error("[CallbackExecutor] Błąd podczas przetwarzania callbacków dla tenanta {}: {}",
                    tenant.getId(), e.getMessage(), e);
        } finally {
            TenantContext.clear();
        }
    }

    /**
     * Przetwarza pojedynczy callback.
     *
     * <p>Krok 1: Atomowa zmiana statusu PENDING → PROCESSING (ochrona przed double-processing).
     * Jeśli UPDATE zwróci 0 (callback przejęty przez inny węzeł) → pomijamy.
     *
     * <p>Krok 2: Inicjujemy połączenie przez TelephonyAdapter.
     * Sukces → status COMPLETED.
     * Błąd → status FAILED + log ERROR (pętla kontynuuje).
     *
     * @param callback callback do realizacji
     */
    private void processCallback(ScheduledCallback callback) {
        // Atomowa zmiana statusu – ochrona przed race condition przy wielu węzłach
        int updated = callbackRepository.updateStatusIfPending(
                callback.getCallbackId(), callback.getTenantId(), "PROCESSING");

        if (updated == 0) {
            log.debug("[CallbackExecutor] Callback {} już przetwarzany przez inny węzeł – pomijam",
                    callback.getCallbackId());
            return;
        }

        boolean isCampaignCallback = callback.getCampaignId() != null
                && callback.getCampaignContactRecordId() != null;

        // BE-237: everything up to (not including) the Twilio call. An exception here (DB error in the gate, in
        // markAsDialingForCallback, in the agent lookup) means NO call was placed, so the callback goes back to
        // PENDING instead of staying PROCESSING (which would now also reserve the agent) and the batch goes on.
        boolean proceed;
        try {
            proceed = prepareDial(callback, isCampaignCallback);
        } catch (Exception e) {
            log.warn("[CallbackExecutor] Błąd przed inicjacją połączenia dla callbackId={} – cofam do PENDING: {}",
                    callback.getCallbackId(), e.getMessage(), e);
            revertToPendingQuietly(callback);
            return;
        }
        if (!proceed) {
            return;
        }

        CallSession session;
        try {
            String fromNumber = resolveCallbackFromNumber(callback.getTenantId());

            java.util.function.Supplier<CallSession> call = () -> telephonyAdapter.initiateCall(
                    callback.getTenantId(),
                    fromNumber,
                    callback.getPhone(),
                    callback.getAgentId(),
                    callback.getCampaignId(),   // campaignId – null dla callbacków inbound (nie kampanijnych)
                    callback.getCallbackId()    // powiąż kontakt z oddzwonieniem
            );
            session = agentLegs == null || callback.getAgentId() == null ? call.get()
                    : agentLegs.placeCall(callback.getTenantId(), callback.getAgentId(), call);
        } catch (TelephonyAdapter.TelephonyException e) {
            // Definite rejection by the provider: no call exists, the record goes back to the callback queue.
            log.error("[CallbackExecutor] Błąd telefonii dla callbackId={}: {}",
                    callback.getCallbackId(), e.getMessage(), e);
            markFailedQuietly(callback);
            // Cofnij DIALING → CALLBACK: połączenie nie powstało, rekord musi wrócić do kolejki
            if (isCampaignCallback) {
                campaignContactRepository.revertDialingToCallback(
                        callback.getCampaignContactRecordId(),
                        callback.getCampaignId(),
                        callback.getTenantId(),
                        callback.getScheduledAt()
                );
                log.warn("[CallbackExecutor] campaign_contact {} cofnięty DIALING → CALLBACK po błędzie telefonii (callbackId={})",
                        callback.getCampaignContactRecordId(), callback.getCallbackId());
            }
            return;
        } catch (Exception e) {
            // BE-266 / R1: anything else (SDK timeout / ApiConnectionException, failure after the REST call) = OUTCOME
            // UNKNOWN: the call may exist. NEVER revert to CALLBACK / PENDING (second call to the customer): the
            // callback is FAILED (never retried automatically, same owner rule as the BE-237 reaper) and the campaign
            // record follows the "may have been placed" resolution (NO_ANSWER with floored delay / NOT_REACHED).
            lockSkipMetrics.recordCallOutcomeUnknown(LockSkipMetrics.SOURCE_CALLBACK);
            log.warn("[CallbackExecutor] initiateCall zakończone wyjątkiem o nieznanym wyniku (callbackId={}, "
                    + "tenant={}): {} - bez ponownego dzwonienia", callback.getCallbackId(), callback.getTenantId(),
                    e.getClass().getSimpleName());
            markFailedQuietly(callback);
            releaseCampaignRecordQuietly(callback, isCampaignCallback);
            return;
        }

        // BE-266: from here the call EXISTS. Nothing below may revert the callback / record to a re-dialable state;
        // a failure is logged (WARN, no PII) and resolved safely.
        if (isCampaignCallback && session != null && session.getCallId() != null) {
            try {
                saveCampaignCallbackRedisState(callback, session.getCallId());
            } catch (Exception e) {
                lockSkipMetrics.recordCallStateLost(LockSkipMetrics.SOURCE_CALLBACK);
                log.warn("[CallbackExecutor] Połączenie zainicjowane, ale zapis stanu w Redis nie powiódł się "
                        + "(callbackId={}, rekord={}, tenant={}): {} - rekord DIALING -> NO_ANSWER/NOT_REACHED, "
                        + "callback COMPLETED (bez ponownego dzwonienia)",
                        callback.getCallbackId(), callback.getCampaignContactRecordId(), callback.getTenantId(),
                        e.getMessage());
                releaseCampaignRecordQuietly(callback, true);
            }
        }

        // Sukces – oznacz callback jako COMPLETED (kontakt istnieje). Błąd tego zapisu nie cofa niczego:
        // wiersz zostaje PROCESSING, a reaper (BE-237) rozstrzyga go na COMPLETED, bo kontakt istnieje.
        try {
            callbackRepository.updateStatus(callback.getCallbackId(), "COMPLETED", callback.getTenantId());
            log.info("[CallbackExecutor] Oddzwonienie zakończone sukcesem: callbackId={}",
                    callback.getCallbackId());
        } catch (Exception e) {
            log.warn("[CallbackExecutor] Połączenie zainicjowane, ale zapis COMPLETED dla callbacku {} nie powiódł się "
                    + "(zostanie rozstrzygnięty przez reaper): {}", callback.getCallbackId(), e.getMessage());
        }

        // BE-433: the reference lets "nobody took it" put the callback back. Saved AFTER the COMPLETED write, which
        // would otherwise overwrite that PENDING
        saveCallbackRef(callback, session);

        // ring-first for a MOBILE agent - after COMPLETED, which an immediate give-up moves back
        if (agentLegs != null && callback.getAgentId() != null && session != null) {
            agentLegs.ring(callback.getTenantId(), callback.getAgentId(), session.getContactId(), session.getCallId(),
                    callback.getPhone(), callback.getCampaignId());
        }
    }

    private void saveCallbackRef(ScheduledCallback callback, CallSession session) {
        if (session == null || session.getCallId() == null) {
            return;
        }
        try {
            redisTemplate.opsForValue().set(DialerAgentLegs.callbackKey(session.getCallId()),
                    callback.getCallbackId() + "," + callback.getTenantId()
                            + (callback.getCampaignId() != null ? "," + callback.getCampaignId() : ""),
                    1800, TimeUnit.SECONDS);
        } catch (RuntimeException e) {
            log.warn("[CallbackExecutor] Nie zapisano powiązania połączenia z oddzwonieniem: callbackId={}, error={}",
                    callback.getCallbackId(), e.getMessage());
        }
    }

    /** Redis keys that let {@code DialerCallbackHandler} settle the result of a campaign callback call. */
    private void saveCampaignCallbackRedisState(ScheduledCallback callback, String callSid) {
        String redisCallKey = "dialer:call:" + callSid;
        String redisCallbackMarkerKey = "dialer:callback-attempt:" + callSid;

        // Format zgodny z DialerCallbackHandler.onCallHangup(): recordId,campaignId,agentId,tenantId
        // agentId może być null dla callbacków bez przypisanego agenta – używamy zero UUID jako placeholder
        UUID agentId = callback.getAgentId();
        String agentIdStr = agentId != null ? agentId.toString() : "00000000-0000-0000-0000-000000000000";
        String callState = callback.getCampaignContactRecordId() + ","
                + callback.getCampaignId() + ","
                + agentIdStr
                + "," + callback.getTenantId();

        redisTemplate.opsForValue().set(redisCallKey, callState, 1800, TimeUnit.SECONDS);
        redisTemplate.opsForValue().set(redisCallbackMarkerKey, "true", 1800, TimeUnit.SECONDS);

        log.debug("[CallbackExecutor] Redis: dialer:call:{}={}, dialer:callback-attempt:{}=true (TTL 1800s)",
                callSid, callState, callSid);
    }

    /** "Call may have been placed" resolution of the linked campaign record; never throws. */
    private void releaseCampaignRecordQuietly(ScheduledCallback callback, boolean isCampaignCallback) {
        if (!isCampaignCallback) {
            return;
        }
        try {
            progressiveDialerService.releaseCallbackDialAfterMayHaveBeenPlaced(
                    callback.getCampaignContactRecordId(), callback.getCampaignId(), callback.getTenantId());
        } catch (Exception e) {
            log.error("[CallbackExecutor] Nie udało się wyjść z DIALING dla rekordu {} (callbackId={}) - zostaje reaperowi: {}",
                    callback.getCampaignContactRecordId(), callback.getCallbackId(), e.getMessage());
        }
    }

    /**
     * Pre-dial steps: agent availability, the voice-load gate and, for campaign callbacks, DIALING without an
     * attempt increment.
     *
     * @return false = the callback was backed off to PENDING (agent unavailable / busy / lock timeout)
     */
    private boolean prepareDial(ScheduledCallback callback, boolean isCampaignCallback) {
        if (callback.getAgentId() != null) {
            boolean agentAvailable = userService
                    .findAgentByIdAndTenantId(callback.getAgentId(), callback.getTenantId())
                    .map(agent -> agent.getStatus() == AppUser.UserStatus.AVAILABLE)
                    .orElse(false);

            if (!agentAvailable) {
                lockSkipMetrics.recordAgentSkipped(LockSkipMetrics.SOURCE_CALLBACK,
                        LockSkipMetrics.REASON_STATUS_CHANGED);
                log.debug(
                        "[CallbackExecutor] Agent {} niedostępny – cofam callback {} do PENDING",
                        callback.getAgentId(), callback.getCallbackId());
                callbackRepository.updateStatus(callback.getCallbackId(), "PENDING", callback.getTenantId());
                return false;
            }

            // BE-433: a MOBILE agent without a reachable device waits, like an unavailable one
            if (channelEligibility != null
                    && !channelEligibility.canTakePhoneCall(callback.getTenantId(), callback.getAgentId())) {
                callbackRepository.updateStatus(callback.getCallbackId(), "PENDING", callback.getTenantId());
                return false;
            }

            // BE-230 P1: the agent is AVAILABLE per status, but may still hold a voice contact (ringing ASSIGNED,
            // outbound QUEUED) or a DIALING record - checked under the per-agent lock shared with routing / dialer.
            // Busy or lock timeout: the callback goes back to PENDING and is retried on the next tick.
            // BE-237: the callback is already PROCESSING (a reservation visible to routing / dialer from now on until
            // the contact exists), so its own id is excluded - it must not block itself.
            AgentGate gate = campaignContactRepository.checkAgentVoiceFree(callback.getTenantId(),
                    callback.getAgentId(), callback.getCallbackId());
            if (gate != AgentGate.FREE) {
                if (gate == AgentGate.BUSY) {
                    lockSkipMetrics.recordAgentContention(LockSkipMetrics.SOURCE_CALLBACK);
                } else {
                    lockSkipMetrics.recordAgentSkipped(LockSkipMetrics.SOURCE_CALLBACK,
                            LockSkipMetrics.REASON_LOCK_TIMEOUT);
                }
                // DEBUG: the same callback is retried every tick; the volume is visible in the lock-skip metrics
                log.debug(
                        "[CallbackExecutor] Agent {} ma połączenie głosowe / lock niedostępny ({}) – cofam callback {} do PENDING",
                        callback.getAgentId(), gate, callback.getCallbackId());
                callbackRepository.updateStatus(callback.getCallbackId(), "PENDING", callback.getTenantId());
                return false;
            }
        }

        log.info("[CallbackExecutor] Inicjowanie oddzwonienia: callbackId={}, phone={}, agentId={}, tenant={}, kampanijny={}",
                callback.getCallbackId(), PhoneMasking.mask(callback.getPhone()),
                callback.getAgentId(), callback.getTenantId(), isCampaignCallback);

        // Dla callbacków kampanijnych: ustaw status DIALING bez inkrementowania attempt_count
        if (isCampaignCallback) {
            campaignContactRepository.markAsDialingForCallback(
                    callback.getCampaignContactRecordId(),
                    callback.getCampaignId(),
                    callback.getTenantId()
            );
            log.debug("[CallbackExecutor] campaign_contact {} → DIALING (callback attempt, bez inkrementacji attempt_count)",
                    callback.getCampaignContactRecordId());
        }
        return true;
    }

    /**
     * FAILED after a telephony / unexpected error; never throws, so the campaign record is still reverted and the
     * batch goes on. If even this write fails the row stays PROCESSING and {@code OrphanedDialingReaper} settles it.
     */
    private void markFailedQuietly(ScheduledCallback callback) {
        try {
            callbackRepository.updateStatus(callback.getCallbackId(), "FAILED", callback.getTenantId());
        } catch (Exception e) {
            log.error("[CallbackExecutor] Nie udało się zapisać FAILED dla callbacku {} (zostanie rozstrzygnięty przez reaper): {}",
                    callback.getCallbackId(), e.getMessage());
        }
    }

    /** Back to PENDING after a failure that happened before any call was placed; never throws. */
    private void revertToPendingQuietly(ScheduledCallback callback) {
        try {
            callbackRepository.updateStatus(callback.getCallbackId(), "PENDING", callback.getTenantId());
        } catch (Exception e) {
            log.warn("[CallbackExecutor] Nie udało się cofnąć callbacku {} do PENDING (zostanie zresetowany przez reaper): {}",
                    callback.getCallbackId(), e.getMessage());
        }
    }

    // =========================================================================
    // Pomocnicze
    // =========================================================================

    /**
     * Resolwuje numer wychodzący ("from") dla oddzwonienia.
     * Priorytet: tenant_twilio_config.phone_number → domyślny numer globalny.
     *
     * @param tenantId UUID tenanta
     * @return numer w formacie E.164
     */
    private String resolveCallbackFromNumber(java.util.UUID tenantId) {
        try {
            String perTenantNumber = tenantTwilioConfigService.getDecryptedConfig(tenantId)
                    .map(cfg -> cfg.phoneNumber())
                    .filter(num -> num != null && !num.isBlank())
                    .orElse(null);
            if (perTenantNumber != null) {
                return perTenantNumber;
            }
        } catch (Exception e) {
            log.warn("[CallbackExecutor] Błąd odczytu per-tenant phone_number, tenant={}: {} – fallback",
                    tenantId, e.getMessage());
        }
        return defaultOutboundNumber;
    }
}
