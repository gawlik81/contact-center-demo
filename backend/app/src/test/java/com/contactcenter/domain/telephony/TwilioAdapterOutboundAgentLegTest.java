package com.contactcenter.domain.telephony;

import com.contactcenter.support.RedisSessionCasStub;
import com.contactcenter.domain.campaign.DialerCallbackHandler;
import com.contactcenter.domain.contact.ContactService;
import com.contactcenter.domain.telephony.ringfirst.AgentLeg;
import com.contactcenter.domain.telephony.ringfirst.AgentLegStatus;
import com.contactcenter.domain.telephony.ringfirst.RingFirstService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** BE-360 at the Twilio adapter boundary (no Twilio account): giving an outbound call up, the in-progress branch. */
@DisplayName("TwilioTelephonyAdapter: noga agenta polaczenia wychodzacego (BE-360)")
class TwilioAdapterOutboundAgentLegTest {

    private static final UUID TENANT = UUID.fromString("00000000-0000-0000-0000-0000000000a1");

    private final ContactService contacts = mock(ContactService.class);
    private final RingFirstService ringFirst = mock(RingFirstService.class);
    private final DialerCallbackHandler campaign = mock(DialerCallbackHandler.class);
    private final TelephonyEventPublisher events = mock(TelephonyEventPublisher.class);
    private final UUID contactId = UUID.randomUUID();
    private final UUID agentId = UUID.randomUUID();
    private TwilioTelephonyAdapter adapter;

    @BeforeEach
    void setUp() {
        adapter = mock(TwilioTelephonyAdapter.class, CALLS_REAL_METHODS);
        adapter.setContactService(contacts);
        adapter.setRingFirstService(ringFirst);
        adapter.setCampaignCallRelease(campaign);
        ReflectionTestUtils.setField(adapter, "eventPublisher", events);
        stringRedis();
        ReflectionTestUtils.setField(adapter, "ringFirstProperties",
                new com.contactcenter.domain.telephony.ringfirst.RingFirstProperties());
        fakeTwilio();
    }

    private org.mockito.MockedStatic<com.twilio.rest.api.v2010.account.Call> sdk;
    private com.twilio.rest.api.v2010.account.CallUpdater updater;

    /** No request ever leaves the process: {@code Call.updater} is mocked, the clients are never used. */
    @SuppressWarnings("unchecked")
    private void fakeTwilio() {
        var clients = mock(com.github.benmanes.caffeine.cache.Cache.class);
        when(clients.get(any(), any())).thenReturn(mock(com.twilio.http.TwilioRestClient.class));
        ReflectionTestUtils.setField(adapter, "clientCache", clients);
        var properties = new com.contactcenter.infrastructure.config.TwilioProperties();
        properties.setAccountSid("AC00000000000000000000000000000000");
        properties.setAuthToken("test-token");
        ReflectionTestUtils.setField(adapter, "twilioProperties", properties);
        updater = mock(com.twilio.rest.api.v2010.account.CallUpdater.class);
        when(updater.setStatus(any(com.twilio.rest.api.v2010.account.Call.UpdateStatus.class))).thenReturn(updater);
        sdk = org.mockito.Mockito.mockStatic(com.twilio.rest.api.v2010.account.Call.class);
        sdk.when(() -> com.twilio.rest.api.v2010.account.Call.updater(any(String.class))).thenReturn(updater);
    }

    @org.junit.jupiter.api.AfterEach
    void closeSdk() {
        sdk.close();
    }

    private CallSession session(Instant clientAnsweredAt) {
        CallSession session = CallSession.builder().callId("CA_be360").tenantId(TENANT).agentId(agentId)
                .contactId(contactId).direction("OUTBOUND").status(CallSession.CallStatus.RINGING)
                .clientAnsweredAt(clientAnsweredAt).build();
        org.mockito.Mockito.doReturn(session).when(adapter).getCallSession(any());
        ReflectionTestUtils.setField(adapter, "redisTemplate", redisWith(session));
        return session;
    }

    @SuppressWarnings("unchecked")
    private static org.springframework.data.redis.core.RedisTemplate<String, Object> redisWith(CallSession session) {
        var redis = mock(org.springframework.data.redis.core.RedisTemplate.class);
        var ops = mock(org.springframework.data.redis.core.ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        when(ops.get(any())).thenReturn(session);
        RedisSessionCasStub.stub(redis);
        return redis;
    }

    @Test
    @DisplayName("nieudana noga: kontakt ERROR, rekord kampanii zwolniony, CALL_HANGUP agent-leg-failed")
    void failedLegGivesTheCallUp() {
        session(null);

        adapter.abortOutboundCall(TENANT, contactId, true);

        verify(contacts).updateContactStatusIfNotTerminal(eq(contactId), eq(TENANT), eq("ERROR"), any());
        verify(campaign).releaseCallAbortedWithoutAgentTarget("CA_be360");
        verify(events).publishHangup(eq("CA_be360"), eq(contactId), eq(TENANT), eq(agentId), any(), any(),
                eq(TelephonyAdapter.OUTCOME_AGENT_LEG_FAILED));
    }

    @Test
    @DisplayName("agent zrezygnowal przed odebraniem przez klienta: NOT_REACHED, bez zwalniania rekordu")
    void agentGaveUpBeforeTheCustomerAnswered() {
        session(null);

        adapter.abortOutboundCall(TENANT, contactId, false);

        verify(contacts).updateContactStatusIfNotTerminal(eq(contactId), eq(TENANT), eq("NOT_REACHED"), any());
        verify(campaign, never()).releaseCallAbortedWithoutAgentTarget(any());
    }

    @Test
    @DisplayName("agent wyszedl z odebranej rozmowy: nic (konferencja konczy sie sama)")
    void nothingToDoForAnAnsweredCall() {
        session(Instant.now());

        adapter.abortOutboundCall(TENANT, contactId, false);

        verify(contacts, never()).updateContactStatusIfNotTerminal(any(), any(), any(), any());
    }

    @Test
    @DisplayName("odebranie przez klienta przy istniejacej nodze: kontakt ACTIVE, bez drugiego dzwonienia")
    void customerAnswerWithALivingLegDoesNotDialAgain() {
        when(ringFirst.findCurrentAttempt(TENANT, contactId)).thenReturn(Optional.of(leg(AgentLegStatus.RINGING, true)));

        Boolean handled = ReflectionTestUtils.invokeMethod(adapter, "handledByOutboundAgentLeg", session(null));

        assertThat(handled).isTrue();
        verify(contacts).updateContactStatusIfNotTerminal(contactId, TENANT, "ACTIVE", null);
    }

    @Test
    @DisplayName("bez nogi outbound (web, oddzwonienia): dotychczasowa sciezka")
    void otherCallsKeepTheirPath() {
        when(ringFirst.findCurrentAttempt(TENANT, contactId)).thenReturn(Optional.of(leg(AgentLegStatus.RINGING, false)));

        Boolean handled = ReflectionTestUtils.invokeMethod(adapter, "handledByOutboundAgentLeg", session(null));

        assertThat(handled).isFalse();
    }

    /** A real Redis: the markers are shared by all instances and written partly by a Lua script. */
    private void stringRedis() {
        redisStrings = com.contactcenter.support.RedisTestContainer.stringTemplate();
        ReflectionTestUtils.setField(adapter, "stringRedisTemplate", redisStrings);
    }

    private org.springframework.data.redis.core.StringRedisTemplate redisStrings;

    private String abortMarker() {
        return redisStrings.opsForValue().get("call-abort-pending:" + TENANT + ":" + contactId);
    }

    /** A session that keeps what the adapter saves, like the real store. */
    @SuppressWarnings("unchecked")
    private java.util.concurrent.atomic.AtomicReference<Object> statefulSession() {
        var stored = new java.util.concurrent.atomic.AtomicReference<Object>(session(null));
        var redis = mock(org.springframework.data.redis.core.RedisTemplate.class);
        var ops = mock(org.springframework.data.redis.core.ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        when(ops.get(any())).thenAnswer(inv -> stored.get());
        org.mockito.Mockito.doAnswer(inv -> {
            stored.set(inv.getArgument(1));
            return null;
        }).when(ops).set(any(), any(), any(java.time.Duration.class));
        RedisSessionCasStub.stub(redis);
        ReflectionTestUtils.setField(adapter, "redisTemplate", redis);
        org.mockito.Mockito.doAnswer(inv -> stored.get()).when(adapter).getCallSession(any());
        return stored;
    }

    private void webhook(String status) {
        adapter.handleWebhookStatusUpdate("CA_be360", "+48555010001", "+48555010123", status, TENANT,
                "outbound-api");
    }

    private void updateFails(int times) {
        var stubbing = when(updater.update(any(com.twilio.http.TwilioRestClient.class)));
        for (int i = 0; i < times; i++) {
            stubbing = stubbing.thenThrow(new com.twilio.exception.ApiConnectionException("timeout"));
        }
        stubbing.thenReturn(null);
    }

    private void abortFails(boolean agentFailed) {
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> adapter.abortOutboundCall(TENANT, contactId, agentFailed))
                .isInstanceOf(com.twilio.exception.ApiConnectionException.class);
    }

    private void verifyUpdates(int count) {
        verify(updater, org.mockito.Mockito.times(count)).update(any(com.twilio.http.TwilioRestClient.class));
    }

    @Test
    @DisplayName("po agent-leg-failed webhook 'completed' klienta nie daje drugiego CALL_HANGUP ani nie nadpisuje wyniku")
    void customerCompletedAfterAFailedLegIsSuppressed() {
        session(null);
        ReflectionTestUtils.setField(adapter, "contactEventService",
                mock(com.contactcenter.domain.contact.ContactEventService.class));

        adapter.abortOutboundCall(TENANT, contactId, true);
        adapter.abortOutboundCall(TENANT, contactId, true); // ring-first and the in-progress webhook may both abort
        adapter.handleWebhookStatusUpdate("CA_be360", "+48555010001", "+48555010123", "completed", TENANT,
                "outbound-api");

        verify(events, org.mockito.Mockito.times(1)).publishHangup(any(), any(), any(), any(), any(), any(), any());
        verify(contacts, never()).updateContactStatusIfNotTerminal(any(), any(), eq("NOT_REACHED"), any());
        verify(contacts, never()).updateContactStatusIfNotTerminal(any(), any(), eq("COMPLETED"), any());
    }

    @Test
    @DisplayName("bez nieudanej nogi webhook 'completed' klienta publikuje CALL_HANGUP jak dotad")
    void customerCompletedIsReportedOtherwise() {
        session(null);
        ReflectionTestUtils.setField(adapter, "contactEventService",
                mock(com.contactcenter.domain.contact.ContactEventService.class));

        adapter.handleWebhookStatusUpdate("CA_be360", "+48555010001", "+48555010123", "completed", TENANT,
                "outbound-api");

        verify(events).publishHangup(eq("CA_be360"), eq(contactId), eq(TENANT), eq(agentId), any(), any(),
                eq("completed"));
        verify(contacts).updateContactStatusIfNotTerminal(eq(contactId), eq(TENANT), eq("NOT_REACHED"), any());
    }

    @Test
    @DisplayName("noga wychodzaca dzwoni czas dzwonienia tenanta (timeout przekazany dostawcy)")
    void providerTimeoutIsTheRingTimeOfTheAttempt() {
        var creator = mock(com.twilio.rest.api.v2010.account.CallCreator.class);
        var request = new com.contactcenter.domain.telephony.ringfirst.AgentLegRequest(UUID.randomUUID(), TENANT,
                contactId, agentId, null, "label", 25, true);

        adapter.configureAgentLegCreator(creator, request, "https://example.test/webhooks/twilio");

        verify(creator).setTimeout(25);
    }

    @Test
    @DisplayName("callback z contactId: CallSid zapisany na kontakcie rezerwacji")
    void callbackLinksTheReservedContact() {
        adapter.linkReservedContact("CA_be360", TENANT, contactId);

        verify(contacts).backfillCallSidInMetadata(contactId, "CA_be360", TENANT);
    }

    private com.contactcenter.domain.contact.ContactEventService stages() {
        var stages = mock(com.contactcenter.domain.contact.ContactEventService.class);
        ReflectionTestUtils.setField(adapter, "contactEventService", stages);
        return stages;
    }

    @Test
    @DisplayName("hangupCall rownolegle z agent-leg-failed: bez drugiego CALL_HANGUP, wynik zostaje ERROR")
    void hangupAfterAFailedLegReportsNothingMore() {
        session(null); // the Redis stub keeps returning the live session: hangupCall read it before the abort saved
        stages();

        adapter.abortOutboundCall(TENANT, contactId, true);
        adapter.hangupCall("CA_be360");

        verify(events, org.mockito.Mockito.times(1)).publishHangup(any(), any(), any(), any(), any(), any(), any());
        verify(contacts, never()).updateContactStatusOnTelephonyEvent(any(), any(), any(), any());
        verify(contacts, org.mockito.Mockito.times(2))
                .updateContactStatusIfNotTerminal(eq(contactId), eq(TENANT), eq("ERROR"), any());
    }

    @Test
    @DisplayName("hangupCall przy zywej nodze bez agentCallSid w sesji: noge konczy koordynator")
    void hangupEndsALiveLegThroughTheCoordinator() {
        session(null);
        stages();
        when(ringFirst.findCurrentAttempt(TENANT, contactId)).thenReturn(Optional.of(leg(AgentLegStatus.RINGING, true)));
        when(ringFirst.onCustomerHangup(TENANT, contactId)).thenReturn(true);

        adapter.hangupCall("CA_be360");

        verify(ringFirst).onCustomerHangup(TENANT, contactId);
        verify(contacts).updateContactStatusOnTelephonyEvent(eq(contactId), eq(TENANT), eq("NOT_REACHED"), any());
    }

    @Test
    @DisplayName("klient nie odbiera (webhook no-answer) przy zywej nodze: noga konczona, kontakt NOT_REACHED")
    void customerNoAnswerWebhookEndsTheLeg() {
        session(null);
        stages();
        when(ringFirst.onCustomerHangup(TENANT, contactId)).thenReturn(true);

        adapter.handleWebhookStatusUpdate("CA_be360", "+48555010001", "+48555010123", "no-answer", TENANT,
                "outbound-api");

        verify(ringFirst).onCustomerHangup(TENANT, contactId);
        verify(contacts).updateContactStatusIfNotTerminal(eq(contactId), eq(TENANT), eq("NOT_REACHED"), any());
    }

    @Test
    @DisplayName("abort zapisuje sesje ENDED: powtorka nic nie robi")
    @SuppressWarnings("unchecked")
    void repeatedAbortIsANoOp() {
        CallSession live = session(null);
        stages();
        var stored = new java.util.concurrent.atomic.AtomicReference<Object>(live);
        var redis = mock(org.springframework.data.redis.core.RedisTemplate.class);
        var ops = mock(org.springframework.data.redis.core.ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        when(ops.get(any())).thenAnswer(inv -> stored.get());
        org.mockito.Mockito.doAnswer(inv -> {
            stored.set(inv.getArgument(1));
            return null;
        }).when(ops).set(any(), any(), any(java.time.Duration.class));
        RedisSessionCasStub.stub(redis);
        ReflectionTestUtils.setField(adapter, "redisTemplate", redis);
        org.mockito.Mockito.doAnswer(inv -> stored.get()).when(adapter).getCallSession(any());

        adapter.abortOutboundCall(TENANT, contactId, true);
        adapter.abortOutboundCall(TENANT, contactId, true);

        assertThat(((CallSession) stored.get()).getStatus()).isEqualTo(CallSession.CallStatus.ENDED);
        verify(campaign, org.mockito.Mockito.times(1)).releaseCallAbortedWithoutAgentTarget("CA_be360");
    }

    @Test
    @DisplayName("nieczytelny magazyn nog przy agencie MOBILE: telefon nie jest wydzwaniany drugi raz")
    void unreadableLegStoreNeverDialsAMobileAgentAgain() {
        when(ringFirst.findCurrentAttempt(TENANT, contactId)).thenThrow(new IllegalStateException("redis down"));
        var resolver = mock(com.contactcenter.domain.mobiledevice.AgentVoiceAddressResolver.class);
        when(resolver.resolve(TENANT, agentId)).thenReturn(Optional.of(
                new com.contactcenter.domain.mobiledevice.AgentVoiceAddress(agentId,
                        com.contactcenter.domain.mobiledevice.VoiceEndpoint.MOBILE, "agent_x")));
        adapter.setVoiceAddressResolver(resolver);

        Boolean handled = ReflectionTestUtils.invokeMethod(adapter, "handledByOutboundAgentLeg", session(null));

        assertThat(handled).isTrue();
    }

    private void verifyHangupsPublished(int count) {
        verify(events, org.mockito.Mockito.times(count)).publishHangup(any(), any(), any(), any(), any(), any(),
                eq(TelephonyAdapter.OUTCOME_AGENT_LEG_FAILED));
    }

    @Test
    @DisplayName("publikacja rzuca AmqpException: ponowienie publikuje dokladnie raz")
    void failedPublicationIsRetried() {
        session(null);
        stages();
        org.mockito.Mockito.doThrow(new org.springframework.amqp.AmqpException("broker down")).doNothing()
                .when(events).publishHangup(any(), any(), any(), any(), any(), any(), any());

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> adapter.abortOutboundCall(TENANT, contactId, true))
                .isInstanceOf(org.springframework.amqp.AmqpException.class);
        verify(updater).update(any(com.twilio.http.TwilioRestClient.class)); // the customer leg was ended first

        adapter.retryPendingAbort(TENANT, contactId);
        adapter.retryPendingAbort(TENANT, contactId);

        verifyHangupsPublished(2); // the failed attempt and the one successful retry
    }

    @Test
    @DisplayName("nieudane zakonczenie nogi klienta: wyjatek, bez eventu, ponowienie konczy i publikuje")
    void failedCustomerHangupIsRetried() {
        session(null);
        stages();
        when(updater.update(any(com.twilio.http.TwilioRestClient.class)))
                .thenThrow(new com.twilio.exception.ApiConnectionException("timeout")).thenReturn(null);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> adapter.abortOutboundCall(TENANT, contactId, true))
                .isInstanceOf(com.twilio.exception.ApiConnectionException.class);
        verifyHangupsPublished(0);

        adapter.retryPendingAbort(TENANT, contactId);

        verify(updater, org.mockito.Mockito.times(2)).update(any(com.twilio.http.TwilioRestClient.class));
        verifyHangupsPublished(1);
    }

    @Test
    @DisplayName("noga rozlaczona przez agenta, anulowanie zawodzi, klient odbiera, druga proba zawodzi: ponowienie przerywa")
    void anAgentLeftMarkerIsUpgradedToFailed() {
        var stored = statefulSession();
        stages();
        updateFails(2);
        when(ringFirst.findCurrentAttempt(TENANT, contactId))
                .thenReturn(Optional.of(leg(AgentLegStatus.ENDED, true)));
        abortFails(false);
        assertThat(abortMarker()).isEqualTo("left");
        redisStrings.expire("call-abort-pending:" + TENANT + ":" + contactId, java.time.Duration.ofSeconds(100));

        webhook("in-progress"); // the second attempt, as a failed leg, fails too

        assertThat(((CallSession) stored.get()).getClientAnsweredAt()).isNotNull();
        verify(ringFirst).watchAbortRetry(TENANT, contactId);
        assertThat(abortMarker()).isEqualTo("failed");
        assertThat(redisStrings.getExpire("call-abort-pending:" + TENANT + ":" + contactId))
                .isBetween(1L, 100L); // the upgrade does not renew the TTL
        verifyHangupsPublished(0);

        adapter.retryPendingAbort(TENANT, contactId);
        adapter.retryPendingAbort(TENANT, contactId);
        webhook("completed");

        verifyUpdates(3);
        verifyHangupsPublished(1);
        verify(events, org.mockito.Mockito.times(1)).publishHangup(any(), any(), any(), any(), any(), any(), any());
        assertThat(abortMarker()).isNull();
    }

    @Test
    @DisplayName("ponowienie na sesji ENDED (znacznik): nieudana publikacja z webhooka, potem dokladnie jeden CALL_HANGUP")
    void theMarkerLetsARetryRunOnAnEndedSession() {
        var stored = statefulSession();
        stages();
        updateFails(1);
        org.mockito.Mockito.doThrow(new org.springframework.amqp.AmqpException("broker down")).doNothing()
                .when(events).publishHangup(any(), any(), any(), any(), any(), any(), any());
        abortFails(true);

        webhook("completed"); // the customer is gone; the publication fails

        assertThat(((CallSession) stored.get()).getStatus()).isEqualTo(CallSession.CallStatus.ENDED);
        verify(ringFirst).watchAbortRetry(TENANT, contactId);

        adapter.retryPendingAbort(TENANT, contactId);
        adapter.retryPendingAbort(TENANT, contactId);

        verifyHangupsPublished(2); // the failed one and exactly one successful
        assertThat(abortMarker()).isNull();
    }

    @Test
    @DisplayName("webhook 'completed' klienta przy nieudanym przerwaniu: agent-leg-failed od razu, bez Twilio")
    void customerCompletedWhileTheAbortIsPendingReportsAtOnce() {
        statefulSession();
        stages();
        updateFails(1);
        abortFails(true);

        webhook("completed");

        verifyHangupsPublished(1);
        verify(events, org.mockito.Mockito.times(1)).publishHangup(any(), any(), any(), any(), any(), any(), any());
        verifyUpdates(1);
        verify(contacts, never()).updateContactStatusIfNotTerminal(any(), any(), eq("NOT_REACHED"), any());

        adapter.retryPendingAbort(TENANT, contactId);
        webhook("completed");

        verifyUpdates(1);
        verifyHangupsPublished(1);
    }

    @Test
    @DisplayName("nieczytelny znacznik to nie 'brak pracy': ponowienie rzuca, obserwacja zostaje")
    void anUnreadableMarkerKeepsTheWatch() {
        statefulSession();
        stages();
        updateFails(1);
        abortFails(true);
        var broken = mock(org.springframework.data.redis.core.StringRedisTemplate.class);
        when(broken.opsForValue()).thenThrow(new org.springframework.data.redis.RedisConnectionFailureException("x"));
        ReflectionTestUtils.setField(adapter, "stringRedisTemplate", broken);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> adapter.retryPendingAbort(TENANT, contactId))
                .isInstanceOf(org.springframework.data.redis.RedisConnectionFailureException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> adapter.abortOutboundCall(TENANT, contactId, true))
                .isInstanceOf(org.springframework.data.redis.RedisConnectionFailureException.class);
    }

    @Test
    @DisplayName("znacznik nie do zapisania: sesja wraca do stanu sprzed przerwania, zeby dalo sie ponowic")
    void withoutAMarkerTheSessionIsRestored() {
        var stored = statefulSession();
        stages();
        updateFails(1);
        var broken = mock(org.springframework.data.redis.core.StringRedisTemplate.class);
        when(broken.opsForValue()).thenThrow(new org.springframework.data.redis.RedisConnectionFailureException("x"));
        ReflectionTestUtils.setField(adapter, "stringRedisTemplate", broken);

        abortFails(false);

        assertThat(((CallSession) stored.get()).getStatus()).isEqualTo(CallSession.CallStatus.RINGING);
    }

    @org.junit.jupiter.params.ParameterizedTest(name = "code={0}, status={1}")
    @org.junit.jupiter.params.provider.CsvSource({"21220, 400", "20404, 404", "0, 404"})
    @DisplayName("21220 i 'not found' od Twilio znacza, ze polaczenie juz sie skonczylo")
    void anAlreadyFinishedCallCountsAsEnded(int code, int status) {
        statefulSession();
        stages();
        when(updater.update(any(com.twilio.http.TwilioRestClient.class)))
                .thenThrow(new com.twilio.exception.ApiException("gone", code, null, status, null));

        adapter.abortOutboundCall(TENANT, contactId, true);

        verifyHangupsPublished(1);
        assertThat(abortMarker()).isNull();
    }

    // --- BE-433: dialer / callback legs ----------------------------------------------------------------

    private AgentLeg takeoverLeg(AgentLegStatus status,
                                 com.contactcenter.domain.telephony.ringfirst.AgentLegOutcome outcome) {
        return leg(status, true).toBuilder().takeover(true).outcome(outcome).build();
    }

    private void currentLeg(AgentLegStatus status,
                            com.contactcenter.domain.telephony.ringfirst.AgentLegOutcome outcome) {
        when(ringFirst.findCurrentAttempt(TENANT, contactId)).thenReturn(Optional.of(takeoverLeg(status, outcome)));
    }

    @Test
    @DisplayName("BE-433: odebranie przez klienta przy nodze czekajacej na przekazanie: ACTIVE, bez przerywania")
    void endedTakeoverLegKeepsTheCustomer() {
        currentLeg(AgentLegStatus.ENDED, com.contactcenter.domain.telephony.ringfirst.AgentLegOutcome.NO_ANSWER);
        statefulSession();

        webhook("in-progress");

        verify(contacts).updateContactStatusIfNotTerminal(contactId, TENANT, "ACTIVE", null);
        verifyUpdates(0);
        verifyHangupsPublished(0);
    }

    @Test
    @DisplayName("BE-433: noga NOT_CREATED: nikt nie przejmie, klient rozlaczony od razu")
    void refusedTakeoverLegGivesTheCallUp() {
        currentLeg(AgentLegStatus.ENDED, com.contactcenter.domain.telephony.ringfirst.AgentLegOutcome.NOT_CREATED);
        statefulSession();
        stages();

        webhook("in-progress");

        verifyHangupsPublished(1);
    }

    @Test
    @DisplayName("BE-433: klient odklada, gdy dzwoni noga albo trwa przekazanie: ABANDONED, rekord zwolniony")
    void customerHangupBeforeAnyAgentAnswered() {
        for (AgentLegStatus status : new AgentLegStatus[] {AgentLegStatus.RINGING, AgentLegStatus.ENDED}) {
            org.mockito.Mockito.clearInvocations(contacts, campaign, ringFirst);
            currentLeg(status, null);
            var stored = statefulSession();
            stored.set(((CallSession) stored.get()).withClientAnsweredAt(Instant.now()));
            stages();

            webhook("completed");

            verify(contacts).updateContactStatusIfNotTerminal(eq(contactId), eq(TENANT), eq("ABANDONED"), any());
            verify(campaign).releaseCallAbortedWithoutAgentTarget("CA_be360");
            verify(ringFirst).onCustomerHangup(TENANT, contactId);
        }
    }

    @Test
    @DisplayName("BE-433: zmiana agenta i podpiecie nogi web sa zapisywane transakcja Redis (WATCH), bez gubienia pol")
    @SuppressWarnings("unchecked")
    void sessionIsUpdatedAtomicallyOnRealRedis() {
        var factory = com.contactcenter.support.RedisTestContainer.stringTemplate().getConnectionFactory();
        var redis = new com.contactcenter.infrastructure.config.RedisConfig().redisTemplate(factory);
        CallSession live = session(null).withCallId("CA_" + UUID.randomUUID());
        redis.opsForValue().set("call-session:" + live.getCallId(), live, java.time.Duration.ofMinutes(5));
        ReflectionTestUtils.setField(adapter, "redisTemplate", redis);
        UUID next = UUID.randomUUID();

        adapter.reassignCallAgent(live.getCallId(), next);

        CallSession saved = adapter.getSession(live.getCallId()).orElseThrow();
        assertThat(saved.getAgentId()).isEqualTo(next);
        assertThat(saved.getContactId()).isEqualTo(contactId);
        assertThat(saved.getStatus()).isEqualTo(CallSession.CallStatus.RINGING);
    }

    private AgentLeg leg(AgentLegStatus status, boolean outbound) {
        return AgentLeg.builder().attemptId(UUID.randomUUID()).tenantId(TENANT).contactId(contactId).agentId(agentId)
                .status(status).outbound(outbound).build();
    }
}
