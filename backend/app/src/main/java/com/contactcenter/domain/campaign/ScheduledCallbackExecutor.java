package com.contactcenter.domain.campaign;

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

        try {
            String fromNumber = resolveCallbackFromNumber(callback.getTenantId());

            CallSession session = telephonyAdapter.initiateCall(
                    callback.getTenantId(),
                    fromNumber,
                    callback.getPhone(),
                    callback.getAgentId(),
                    callback.getCampaignId(),   // campaignId – null dla callbacków inbound (nie kampanijnych)
                    callback.getCallbackId()    // powiąż kontakt z oddzwonieniem
            );

            // Dla callbacków kampanijnych: zapisz klucze Redis umożliwiające obsługę wyniku przez DialerCallbackHandler
            if (isCampaignCallback && session != null && session.getCallId() != null) {
                String callSid = session.getCallId();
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

            // Sukces – oznacz callback jako COMPLETED
            callbackRepository.updateStatus(callback.getCallbackId(), "COMPLETED", callback.getTenantId());

            log.info("[CallbackExecutor] Oddzwonienie zakończone sukcesem: callbackId={}",
                    callback.getCallbackId());

        } catch (TelephonyAdapter.TelephonyException e) {
            log.error("[CallbackExecutor] Błąd telefonii dla callbackId={}: {}",
                    callback.getCallbackId(), e.getMessage(), e);
            markFailedQuietly(callback);
            // Cofnij DIALING → CALLBACK: initiateCall() nie zostało wykonane, rekord musi wrócić do kolejki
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

        } catch (Exception e) {
            log.error("[CallbackExecutor] Nieoczekiwany błąd dla callbackId={}: {}",
                    callback.getCallbackId(), e.getMessage(), e);
            markFailedQuietly(callback);
            if (isCampaignCallback) {
                campaignContactRepository.revertDialingToCallback(
                        callback.getCampaignContactRecordId(),
                        callback.getCampaignId(),
                        callback.getTenantId(),
                        callback.getScheduledAt()
                );
                log.warn("[CallbackExecutor] campaign_contact {} cofnięty DIALING → CALLBACK po nieoczekiwanym błędzie (callbackId={})",
                        callback.getCampaignContactRecordId(), callback.getCallbackId());
            }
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
                callback.getCallbackId(), maskPhone(callback.getPhone()),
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

    /**
     * Maskuje numer telefonu dla logów (widoczne ostatnie 4 cyfry).
     *
     * @param phone numer telefonu
     * @return zamaskowany numer
     */
    private String maskPhone(String phone) {
        if (phone == null || phone.length() <= 4) {
            return "****";
        }
        return phone.substring(0, phone.length() - 4).replaceAll("\\d", "*")
                + phone.substring(phone.length() - 4);
    }
}
