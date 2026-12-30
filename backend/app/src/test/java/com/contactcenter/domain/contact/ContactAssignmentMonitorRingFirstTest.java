package com.contactcenter.domain.contact;

import com.contactcenter.domain.customer.CustomerService;
import com.contactcenter.domain.queue.QueueService;
import com.contactcenter.domain.telephony.ringfirst.RingFirstService;
import com.contactcenter.domain.websocket.WebSocketEventBroadcaster;
import com.contactcenter.security.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** BE-356: ring-first and the assignment monitor - the shield for a ringing leg, and its bound. */
@DisplayName("ContactAssignmentMonitor - noga ring-first (BE-356)")
class ContactAssignmentMonitorRingFirstTest {

    private static final UUID TENANT_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID QUEUE_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID CONTACT_ID = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final UUID AGENT_ID = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");

    private final ContactRepository contactRepository = mock(ContactRepository.class);
    private final WebSocketEventBroadcaster broadcaster = mock(WebSocketEventBroadcaster.class);
    private final RabbitTemplate rabbitTemplate = mock(RabbitTemplate.class);
    private final StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
    @SuppressWarnings("unchecked")
    private final ValueOperations<String, String> valueOps = mock(ValueOperations.class);
    private final RingFirstService ringFirst = mock(RingFirstService.class);

    private ContactAssignmentMonitor monitor;
    private Contact contact;

    @BeforeEach
    void setUp() {
        monitor = new ContactAssignmentMonitor(contactRepository, mock(CustomerService.class),
                mock(QueueService.class), broadcaster, rabbitTemplate, redisTemplate);
        monitor.setRingFirstService(ringFirst);
        Instant now = Instant.now();
        contact = Contact.builder().contactId(CONTACT_ID).tenantId(TENANT_ID).queueId(QUEUE_ID).agentId(AGENT_ID)
                .channel("PHONE").direction("INBOUND").status("ASSIGNED").startedAt(now.minusSeconds(60))
                .assignedAt(now.minusSeconds(40)).build();
        when(contactRepository.findStaleAssignedContacts(any())).thenReturn(List.of(contact));
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("BE-360: nogi wychodzace sa rekoncyliowane w kazdym przebiegu, takze bez kontaktow ASSIGNED")
    void outboundLegsAreReconciledOnEveryPass() {
        when(contactRepository.findStaleAssignedContacts(any())).thenReturn(List.of());

        monitor.checkStaleAssignments();

        verify(ringFirst).reconcileOutboundLegs();
    }

    @Test
    @DisplayName("noga jeszcze dzwoni: bez re-wysyłki WS, bez licznika prób, bez resetu - kontakt nietknięty")
    void ringingLegShieldsTheContact() {
        when(ringFirst.isLegInFlight(TENANT_ID, CONTACT_ID)).thenReturn(true);
        when(valueOps.get(anyString())).thenReturn("3"); // would be a reset without the shield

        monitor.checkStaleAssignments();

        verifyNoInteractions(broadcaster, rabbitTemplate);
        verify(valueOps, never()).get(anyString());
        verify(valueOps, never()).set(anyString(), anyString(), org.mockito.ArgumentMatchers.anyLong(),
                any(java.util.concurrent.TimeUnit.class));
        verify(contactRepository, never()).resetAssignmentIfAssigned(any(), any(), any(), any());
        verify(ringFirst, never()).onContactReleased(any(), any());
    }

    @Test
    @DisplayName("tarcza wygasła (noga bez callbacków dłużej niż limit): monitor działa jak przed BE-356, a po resecie kończy nogę")
    void expiredShieldFallsBackAndEndsTheLeg() {
        when(ringFirst.isLegInFlight(TENANT_ID, CONTACT_ID)).thenReturn(false);
        when(valueOps.get(anyString())).thenReturn("3");
        when(contactRepository.resetAssignmentIfAssigned(CONTACT_ID, TENANT_ID, contact.getStartedAt(), AGENT_ID))
                .thenReturn(1);

        monitor.checkStaleAssignments();

        verify(rabbitTemplate).convertAndSend(anyString(), eq("contact.queued"), any(Object.class));
        verify(ringFirst).onContactReleased(TENANT_ID, CONTACT_ID);
    }

    @Test
    @DisplayName("reset nieudany (kontakt już przejęty): noga nie jest ruszana")
    void legUntouchedWhenResetDidNotHappen() {
        when(ringFirst.isLegInFlight(TENANT_ID, CONTACT_ID)).thenReturn(false);
        when(valueOps.get(anyString())).thenReturn("3");
        when(contactRepository.resetAssignmentIfAssigned(any(), any(), any(), any())).thenReturn(0);

        monitor.checkStaleAssignments();

        verify(ringFirst, never()).onContactReleased(any(), any());
    }

    @Test
    @DisplayName("nieczytelny rejestr nóg nie zamraża monitora: działa jak dotąd (re-wysyłka WS)")
    void unreadableStoreDoesNotFreezeTheMonitor() {
        when(ringFirst.isLegInFlight(any(), any())).thenThrow(new IllegalStateException("redis down"));
        when(valueOps.get(anyString())).thenReturn(null); // retry count 0

        monitor.checkStaleAssignments();

        verify(broadcaster).sendToUser(eq(AGENT_ID), any());
    }

    @Test
    @DisplayName("błąd kończenia nogi po resecie nie psuje re-kolejkowania")
    void releaseFailureDoesNotBreakRequeue() {
        when(ringFirst.isLegInFlight(any(), any())).thenReturn(false);
        org.mockito.Mockito.doThrow(new IllegalStateException("boom")).when(ringFirst).onContactReleased(any(), any());
        when(valueOps.get(anyString())).thenReturn("3");
        when(contactRepository.resetAssignmentIfAssigned(any(), any(), any(), any())).thenReturn(1);

        monitor.checkStaleAssignments();

        verify(rabbitTemplate).convertAndSend(anyString(), eq("contact.queued"), any(Object.class));
    }

    // =========================================================================
    // BE-357: reconciliation before the contact is released
    // =========================================================================

    @Test
    @DisplayName("BE-357: tarcza wygasla -> rekoncyliacja z TenantContext tenanta, ktory jest czyszczony; SETTLED = kontakt nietkniety")
    void settledReconciliationLeavesTheContactAlone() {
        when(ringFirst.isLegInFlight(TENANT_ID, CONTACT_ID)).thenReturn(false);
        when(ringFirst.reconcileExpiredLeg(TENANT_ID, CONTACT_ID)).thenAnswer(inv -> {
            org.assertj.core.api.Assertions.assertThat(TenantContext.getTenantIdOrNull()).isEqualTo(TENANT_ID);
            return RingFirstService.ReconcileResult.SETTLED;
        });
        when(valueOps.get(anyString())).thenReturn("3");

        monitor.checkStaleAssignments();

        verify(contactRepository, never()).resetAssignmentIfAssigned(any(), any(), any(), any());
        verifyNoInteractions(broadcaster, rabbitTemplate);
        org.assertj.core.api.Assertions.assertThat(TenantContext.getTenantIdOrNull()).as("cleared").isNull();
    }

    @Test
    @DisplayName("BE-357: dostawca niedostepny (RETRY_LATER): kontakt czeka na nastepny przebieg, bez resetu")
    void retryLaterKeepsTheContact() {
        when(ringFirst.isLegInFlight(TENANT_ID, CONTACT_ID)).thenReturn(false);
        when(ringFirst.reconcileExpiredLeg(TENANT_ID, CONTACT_ID)).thenReturn(RingFirstService.ReconcileResult.RETRY_LATER);
        when(valueOps.get(anyString())).thenReturn("3");

        monitor.checkStaleAssignments();

        verify(contactRepository, never()).resetAssignmentIfAssigned(any(), any(), any(), any());
        verify(ringFirst, never()).onContactReleased(any(), any());
    }

    @Test
    @DisplayName("BE-357: NOTHING_TO_DO albo blad rekoncyliacji: monitor dziala jak dotad (reset + zakonczenie nogi)")
    void nothingToDoOrFailureFallsBackToTheOldRelease() {
        when(ringFirst.isLegInFlight(any(), any())).thenReturn(false);
        when(ringFirst.reconcileExpiredLeg(any(), any()))
                .thenThrow(new IllegalStateException("boom"));
        when(valueOps.get(anyString())).thenReturn("3");
        when(contactRepository.resetAssignmentIfAssigned(any(), any(), any(), any())).thenReturn(1);

        monitor.checkStaleAssignments();

        verify(rabbitTemplate).convertAndSend(anyString(), eq("contact.queued"), any(Object.class));
        verify(ringFirst).onContactReleased(TENANT_ID, CONTACT_ID);
    }

    @Test
    @DisplayName("BE-357: tarcza aktywna -> rekoncyliacja nie jest wolana")
    void activeShieldDoesNotReconcile() {
        when(ringFirst.isLegInFlight(TENANT_ID, CONTACT_ID)).thenReturn(true);

        monitor.checkStaleAssignments();

        verify(ringFirst, never()).reconcileExpiredLeg(any(), any());
    }
}
