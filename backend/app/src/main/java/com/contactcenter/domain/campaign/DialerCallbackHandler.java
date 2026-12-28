package com.contactcenter.domain.campaign;

import java.time.Instant;
import java.util.UUID;

/**
 * Handler wyników połączeń inicjowanych przez Progressive Dialer.
 *
 * <p>Obsługuje trzy scenariusze zakończenia połączenia kampanijnego:
 * <ol>
 *   <li><strong>NO_ANSWER</strong> – brak odpowiedzi po 30s timeout: oznacza rekord
 *       campaign_contact jako NO_ANSWER i ustawia next_attempt_at na teraz + 4h.</li>
 *   <li><strong>ANSWERED</strong> – klient odebrał: aktualizuje status rekordu na CONNECTED
 *       i przekazuje połączenie agentowi przez TelephonyAdapter.</li>
 *   <li><strong>CALLBACK disposition</strong> – agent ustawił dyspozycję CALLBACK:
 *       tworzy rekord {@link ScheduledCallback} z datą/godziną wybraną przez agenta.</li>
 * </ol>
 *
 * <p>Wejście do handlera może być:
 * <ul>
 *   <li>Event RabbitMQ z routingiem {@code call.hangup} lub {@code call.answered}
 *       (gdy provider telefonii obsługuje eventy stanu połączenia)</li>
 *   <li>Wywołanie bezpośrednie przez {@link ProgressiveDialerService} lub kontroler
 *       po otrzymaniu dyspozycji od agenta</li>
 * </ul>
 */
public interface DialerCallbackHandler {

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
    ScheduledCallback handleCallbackDisposition(UUID tenantId, UUID campaignId,
                                                  UUID recordId, UUID agentId,
                                                  String phone, String firstName, String lastName,
                                                  Instant scheduledAt, String notes);

    /**
     * BE-416: a campaign call was aborted after the customer answered because the agent had no dial target (BE-355).
     * Settles the campaign record so that the customer is called again: {@code DIALING -> NO_ANSWER} with the normal
     * retry delay of the campaign, WITHOUT consuming the attempt (the attempt counted at claim is given back; a
     * callback attempt never counted), the agent reservation ({@code dialing_agent_id}, Redis {@code dialer:agent:*})
     * and the call state released. The agent is NOT moved to {@code AFTER_CONTACT} (they took no call). Idempotent:
     * the call state is claimed atomically, so a second call (or the hangup that follows) changes nothing.
     * Runs on the caller's thread and tenant context (no {@code TenantContext} is set or cleared here).
     *
     * @param callSid session id of the customer's call
     * @return {@code true} when the call belonged to a campaign (state found and processed); {@code false} for a manual
     *         call, or one whose state expired / was already settled
     */
    boolean releaseCallAbortedWithoutAgentTarget(String callSid);
}
