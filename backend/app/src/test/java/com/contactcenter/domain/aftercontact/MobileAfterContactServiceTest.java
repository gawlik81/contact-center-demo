package com.contactcenter.domain.aftercontact;

import com.contactcenter.domain.mobiledevice.MobileDeviceService;
import com.contactcenter.domain.telephony.ringfirst.AgentLegEndedEvent;
import com.contactcenter.domain.telephony.ringfirst.AgentLegOutcome;
import com.contactcenter.domain.tenant.Tenant;
import com.contactcenter.domain.user.AppUser.UserStatus;
import com.contactcenter.domain.user.UserService;
import com.contactcenter.security.TenantContext;
import com.contactcenter.support.MutableClock;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@DisplayName("MobileAfterContactService (BE-359)")
class MobileAfterContactServiceTest {

    private static final UUID TENANT = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
    private static final UUID AGENT = UUID.fromString("01234567-89ab-cdef-0123-456789abcdef");
    private static final Instant T0 = Instant.parse("2026-12-28T10:00:00Z");

    private final MutableClock clock = new MutableClock(T0);
    private final InMemoryAfterContactReturnQueue queue = new InMemoryAfterContactReturnQueue();
    private final UserService userService = mock(UserService.class);
    private final MobileDeviceService devices = mock(MobileDeviceService.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final MobileAfterContactService service = new MobileAfterContactService(queue, userService, devices,
            new MobileAfterContactMetrics(meters), clock);

    @BeforeEach
    void setUp() {
        when(devices.mobileAfterContactSeconds(TENANT)).thenReturn(30);
        when(userService.endMobileCall(any(), any(), any(), any())).thenReturn(true);
        when(userService.returnFromAfterContact(any(), any(), any(), any())).thenReturn(true);
        TenantContext.clear();
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private static AgentLegEndedEvent ended(AgentLegOutcome outcome) {
        return new AgentLegEndedEvent(TENANT, UUID.randomUUID(), AGENT, UUID.randomUUID(), "leg", outcome, true,
                T0);
    }

    private double counter(String name, String tagKey, String tagValue) {
        var c = tagKey == null ? meters.find(name).counter() : meters.find(name).tag(tagKey, tagValue).counter();
        return c == null ? 0 : c.count();
    }

    @Test
    @DisplayName("COMPLETED: BUSY -> AFTER_CONTACT (jeden CAS) i powrót zaplanowany po czasie ACW tenanta")
    void completedLegMovesAgentToAfterContactAndSchedulesReturn() {
        service.onAgentLegEnded(ended(AgentLegOutcome.COMPLETED));

        verify(userService).endMobileCall(AGENT, TENANT, UserStatus.AFTER_CONTACT, T0);
        assertThat(queue.all()).singleElement().satisfies(e -> {
            assertThat(e.tenantId()).isEqualTo(TENANT);
            assertThat(e.agentId()).isEqualTo(AGENT);
            assertThat(e.since()).isEqualTo(T0);
            assertThat(e.dueAt()).isEqualTo(T0.plusSeconds(30));
        });
        assertThat(counter(MobileAfterContactMetrics.CALL_ENDED, "result", "after_contact")).isEqualTo(1);
    }

    @Test
    @DisplayName("każdy inny wynik nogi (nieodebrana, anulowana, odmowa przydziału...) nie rusza statusu agenta")
    void otherOutcomesAreIgnored() {
        for (AgentLegOutcome outcome : AgentLegOutcome.values()) {
            if (outcome == AgentLegOutcome.COMPLETED) {
                continue;
            }
            service.onAgentLegEnded(ended(outcome));
        }

        verifyNoInteractions(userService);
        assertThat(queue.all()).isEmpty();
    }

    @Test
    @DisplayName("czas ACW 0: prosto na AVAILABLE, bez AFTER_CONTACT i bez wpisu w kolejce (jedno przejście)")
    void zeroSecondsGoesStraightToAvailable() {
        when(devices.mobileAfterContactSeconds(TENANT)).thenReturn(0);

        service.onAgentLegEnded(ended(AgentLegOutcome.COMPLETED));

        verify(userService).endMobileCall(AGENT, TENANT, UserStatus.AVAILABLE, T0);
        assertThat(queue.all()).isEmpty();
        assertThat(counter(MobileAfterContactMetrics.CALL_ENDED, "result", "available")).isEqualTo(1);
    }

    @Test
    @DisplayName("agent nie jest już BUSY (BREAK/OFFLINE/wyścig): nic się nie zmienia, nic nie jest planowane, metryka not_busy")
    void agentNoLongerBusyKeepsStateAndSchedulesNothing() {
        when(userService.endMobileCall(any(), any(), any(), any())).thenReturn(false);

        service.onAgentLegEnded(ended(AgentLegOutcome.COMPLETED));

        assertThat(queue.all()).isEmpty();
        assertThat(counter(MobileAfterContactMetrics.CALL_ENDED, "result", "skipped")).isEqualTo(1);
        assertThat(counter(MobileAfterContactMetrics.NOT_BUSY, null, null)).isEqualTo(1);
    }

    @Test
    @DisplayName("Redis niedostępny przy planowaniu: agent od razu wraca na AVAILABLE (nie utknie w AFTER_CONTACT), metryka")
    void scheduleFailureReturnsTheAgentAtOnce() {
        queue.failNextSchedule(new IllegalStateException("redis down"));

        service.onAgentLegEnded(ended(AgentLegOutcome.COMPLETED));

        verify(userService).endMobileCall(AGENT, TENANT, UserStatus.AFTER_CONTACT, T0);
        verify(userService).returnFromAfterContact(eq(AGENT), eq(TENANT), eq(T0), any());
        assertThat(counter(MobileAfterContactMetrics.SCHEDULE_FAILED, null, null)).isEqualTo(1);
    }

    @Test
    @DisplayName("błąd zapisu statusu nie wychodzi z listenera (callback ring-first nie może paść), nic nie zaplanowane")
    void failingWriteNeverEscapesTheListener() {
        when(userService.endMobileCall(any(), any(), any(), any())).thenThrow(new IllegalStateException("db down"));

        service.onAgentLegEnded(ended(AgentLegOutcome.COMPLETED));

        assertThat(queue.all()).isEmpty();
    }

    @Test
    @DisplayName("nieczytelny czas ACW: używany jest domyślny (30 s), rozmowa nie zostaje bez obsługi")
    void unreadableAcwTimeFallsBackToDefault() {
        when(devices.mobileAfterContactSeconds(TENANT)).thenThrow(new IllegalStateException("db"));

        service.onAgentLegEnded(ended(AgentLegOutcome.COMPLETED));

        assertThat(queue.all()).singleElement().satisfies(e ->
                assertThat(e.dueAt()).isEqualTo(T0.plusSeconds(30)));
    }

    @Test
    @DisplayName("zapis statusu idzie z jawnym TenantContext tenanta, a poprzedni kontekst wątku jest przywrócony")
    void writeRunsInTheTenantContextAndRestoresThePreviousOne() {
        UUID callerTenant = UUID.randomUUID();
        TenantContext.setTenantId(callerTenant);
        AtomicReference<UUID> seen = new AtomicReference<>();
        doAnswer(inv -> {
            seen.set(TenantContext.getTenantIdOrNull());
            return true;
        }).when(userService).endMobileCall(any(), any(), any(), any());

        service.onAgentLegEnded(ended(AgentLegOutcome.COMPLETED));

        assertThat(seen.get()).isEqualTo(TENANT);
        assertThat(TenantContext.getTenantIdOrNull()).isEqualTo(callerTenant);
    }

    @Test
    @DisplayName("bez kontekstu wątku (job / mock): po operacji kontekst jest pusty (nic nie wycieka)")
    void noContextLeaksFromAThreadWithoutOne() {
        service.onAgentLegEnded(ended(AgentLegOutcome.COMPLETED));

        assertThat(TenantContext.getTenantIdOrNull()).isNull();
    }

    // =========================================================================
    // calls dialled without ring-first
    // =========================================================================

    @Test
    @DisplayName("połączenie kampanijne na telefon: po AFTER_CONTACT od dialera powrót zaplanowany od `since`")
    void dialerCallOnThePhoneSchedulesTheReturn() {
        Instant since = T0.minusSeconds(3);
        service.recordCallLeg(TENANT, AGENT, "CA1", true);

        service.onAfterContactStarted(TENANT, AGENT, "CA1", since);

        assertThat(queue.all()).singleElement().satisfies(e -> {
            assertThat(e.since()).isEqualTo(since);
            assertThat(e.dueAt()).isEqualTo(since.plusSeconds(30));
        });
        // the marker is single-use
        service.onAfterContactStarted(TENANT, AGENT, "CA1", since.plusSeconds(1));
        assertThat(queue.all()).hasSize(1);
        verifyNoInteractions(userService);
    }

    @Test
    @DisplayName("połączenie kampanijne w przeglądarce (WEB) lub bez znacznika: brak automatycznego powrotu")
    void dialerCallInTheBrowserSchedulesNothing() {
        service.recordCallLeg(TENANT, AGENT, "CA1", true);
        service.recordCallLeg(TENANT, AGENT, "CA2", false); // the last dial was to the browser

        service.onAfterContactStarted(TENANT, AGENT, "CA1", T0);
        service.onAfterContactStarted(TENANT, UUID.randomUUID(), "CA2", T0); // never marked

        assertThat(queue.all()).isEmpty();
    }

    @Test
    @DisplayName("S1: znacznik innego (ręcznego) połączenia nie planuje powrotu dla późniejszego połączenia kampanijnego")
    void markerOfAnotherCallNeverSchedulesAReturn() {
        // a manual phone call leaves a marker nobody consumes; the agent then switches to the browser and a campaign
        // call (another call SID) ends in AFTER_CONTACT
        service.recordCallLeg(TENANT, AGENT, "CA-manual", true);

        service.onAfterContactStarted(TENANT, AGENT, "CA-campaign", T0);

        assertThat(queue.all()).isEmpty();
        verifyNoInteractions(userService);
    }

    @Test
    @DisplayName("S2: na ścieżce dialera planowanie idzie PO commicie transakcji handlera (wcześniej job mógłby zobaczyć wpis bez statusu)")
    void dialerScheduleRunsAfterTheTransactionCommits() {
        service.recordCallLeg(TENANT, AGENT, "CA1", true);
        org.springframework.transaction.support.TransactionSynchronizationManager.initSynchronization();
        try {
            service.onAfterContactStarted(TENANT, AGENT, "CA1", T0);

            assertThat(queue.all()).as("nothing before the commit").isEmpty();
            org.springframework.transaction.support.TransactionSynchronizationManager.getSynchronizations()
                    .forEach(org.springframework.transaction.support.TransactionSynchronization::afterCommit);

            assertThat(queue.all()).hasSize(1);
        } finally {
            org.springframework.transaction.support.TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    @DisplayName("S2: ACW 0 na ścieżce dialera: wpis wymagalny od razu po commicie (agent wraca w najbliższym ticku)")
    void dialerWithZeroAcwIsDueImmediatelyAfterCommit() {
        when(devices.mobileAfterContactSeconds(TENANT)).thenReturn(0);
        service.recordCallLeg(TENANT, AGENT, "CA1", true);

        service.onAfterContactStarted(TENANT, AGENT, "CA1", T0);

        assertThat(queue.due(T0, 10)).singleElement().satisfies(e -> assertThat(e.dueAt()).isEqualTo(T0));
    }

    @Test
    @DisplayName("S2: błąd planowania po dialerze: agent wraca od razu (nie zostaje w AFTER_CONTACT)")
    void dialerScheduleFailureReturnsTheAgentAtOnce() {
        service.recordCallLeg(TENANT, AGENT, "CA1", true);
        queue.failNextSchedule(new IllegalStateException("redis down"));

        service.onAfterContactStarted(TENANT, AGENT, "CA1", T0);

        verify(userService).returnFromAfterContact(eq(AGENT), eq(TENANT), eq(T0), any());
    }

    @Test
    @DisplayName("błąd Redis przy planowaniu po dialerze nie wychodzi na zewnątrz, jest liczony w metryce")
    void dialerScheduleFailureNeverEscapes() {
        service.recordCallLeg(TENANT, AGENT, "CA1", true);
        queue.failNextSchedule(new IllegalStateException("redis down"));

        service.onAfterContactStarted(TENANT, AGENT, "CA1", T0);

        assertThat(counter(MobileAfterContactMetrics.SCHEDULE_FAILED, null, null)).isEqualTo(1);
    }

    // =========================================================================
    // the return
    // =========================================================================

    @Test
    @DisplayName("wpis jeszcze nie wymagalny: nic się nie dzieje; po czasie ACW agent wraca (CAS na `since`) i wpis znika")
    void returnHappensOnlyAfterTheAcwTime() {
        service.onMobileCallEnded(TENANT, AGENT);

        clock.advance(Duration.ofSeconds(29));
        assertThat(service.returnDue(100)).isZero();
        verify(userService, never()).returnFromAfterContact(any(), any(), any(), any());

        clock.advance(Duration.ofSeconds(2));
        assertThat(service.returnDue(100)).isEqualTo(1);

        verify(userService).returnFromAfterContact(eq(AGENT), eq(TENANT), eq(T0), any());
        assertThat(queue.all()).isEmpty();
        assertThat(service.returnDue(100)).as("a second pass has nothing left").isZero();
        assertThat(counter(MobileAfterContactMetrics.AUTO_RETURNED, null, null)).isEqualTo(1);
    }

    @Test
    @DisplayName("powrót nieaktualny (agent zmienił status): CAS nic nie robi, wpis jest zdjęty, metryka skipped")
    void obsoleteReturnIsDroppedWithoutEffect() {
        when(userService.returnFromAfterContact(any(), any(), any(), any())).thenReturn(false);
        service.onMobileCallEnded(TENANT, AGENT);
        clock.advance(Duration.ofSeconds(31));

        assertThat(service.returnDue(100)).isZero();

        assertThat(queue.all()).isEmpty();
        assertThat(counter(MobileAfterContactMetrics.RETURN_SKIPPED, null, null)).isEqualTo(1);
    }

    @Test
    @DisplayName("błąd jednego wpisu nie zatrzymuje przebiegu; nieudany zostaje w kolejce do następnego ticku")
    void failingEntryStaysQueuedAndDoesNotStopThePass() {
        UUID other = UUID.randomUUID();
        service.onMobileCallEnded(TENANT, AGENT);
        service.onMobileCallEnded(TENANT, other);
        clock.advance(Duration.ofSeconds(31));
        when(userService.returnFromAfterContact(eq(AGENT), any(), any(), any())).thenThrow(new IllegalStateException("db"));

        assertThat(service.returnDue(100)).isEqualTo(1);

        assertThat(queue.all()).singleElement().satisfies(e -> {
            assertThat(e.agentId()).isEqualTo(AGENT);
            assertThat(e.dueAt()).as("pushed behind the healthy entries").isAfter(clock.instant());
        });
        assertThat(counter(MobileAfterContactMetrics.RETURN_FAILED, null, null)).isEqualTo(1);
        // the next tick (after the retry delay) succeeds
        clock.advance(MobileAfterContactService.RETRY_DELAY.plusSeconds(1));
        when(userService.returnFromAfterContact(eq(AGENT), any(), any(), any())).thenReturn(true);
        assertThat(service.returnDue(100)).isEqualTo(1);
        assertThat(queue.all()).isEmpty();
    }

    @Test
    @DisplayName("zatruty wpis jest ponawiany co 30 s, ale wiek liczy się od `since` (nie od przesuwanego score): po ACW max + 1 h jest porzucany")
    void poisonEntryIsDroppedDespiteRetryLater() {
        service.onMobileCallEnded(TENANT, AGENT);
        Instant since = queue.all().get(0).since();
        when(userService.returnFromAfterContact(any(), any(), any(), any())).thenThrow(new IllegalStateException("db"));

        int passes = 0;
        while (!queue.all().isEmpty() && passes < 1000) {
            clock.advance(MobileAfterContactService.RETRY_DELAY);
            service.returnDue(100);
            passes++;
            if (clock.instant().isBefore(since.plusSeconds(Tenant.MAX_MOBILE_AFTER_CONTACT_SECONDS)
                    .plus(MobileAfterContactService.MAX_RETRY_AGE))) {
                assertThat(queue.all()).as("pass %d: still within the retry window", passes).hasSize(1);
            }
        }

        assertThat(queue.all()).as("dropped, not retried forever").isEmpty();
        assertThat(clock.instant()).isAfter(since.plusSeconds(Tenant.MAX_MOBILE_AFTER_CONTACT_SECONDS)
                .plus(MobileAfterContactService.MAX_RETRY_AGE));
        assertThat(passes).isLessThan(1000);
        assertThat(counter(MobileAfterContactMetrics.DROPPED, null, null)).isEqualTo(1);
    }

    @Test
    @DisplayName("wpisy stale nieudane nie głodzą partii: po porażce są odsunięte, zdrowe przechodzą mimo limitu partii")
    void failingEntriesDoNotStarveTheBatch() {
        UUID bad1 = UUID.randomUUID();
        UUID bad2 = UUID.randomUUID();
        UUID good = UUID.randomUUID();
        service.onMobileCallEnded(TENANT, bad1);
        clock.advance(Duration.ofSeconds(1));
        service.onMobileCallEnded(TENANT, bad2);
        clock.advance(Duration.ofSeconds(1));
        service.onMobileCallEnded(TENANT, good);
        clock.advance(Duration.ofSeconds(40));
        when(userService.returnFromAfterContact(eq(bad1), any(), any(), any())).thenThrow(new IllegalStateException("x"));
        when(userService.returnFromAfterContact(eq(bad2), any(), any(), any())).thenThrow(new IllegalStateException("x"));

        assertThat(service.returnDue(2)).as("first pass: only the two bad ones fit").isZero();
        assertThat(service.returnDue(2)).as("second pass: the good one is no longer behind them").isEqualTo(1);
        verify(userService).returnFromAfterContact(eq(good), eq(TENANT), any(), any());
    }

    @Test
    @DisplayName("powrót idzie z TenantContext tenanta wpisu (job bez kontekstu), a po przebiegu kontekst jest pusty")
    void returnRunsInTheTenantOfTheEntry() {
        service.onMobileCallEnded(TENANT, AGENT);
        clock.advance(Duration.ofSeconds(31));
        AtomicReference<UUID> seen = new AtomicReference<>();
        doAnswer(inv -> {
            seen.set(TenantContext.getTenantIdOrNull());
            return true;
        }).when(userService).returnFromAfterContact(any(), any(), any(), any());

        service.returnDue(100);

        assertThat(seen.get()).isEqualTo(TENANT);
        assertThat(TenantContext.getTenantIdOrNull()).isNull();
    }

    @Test
    @DisplayName("CAS używa dokładnie `since` zapisanego przy wejściu w AFTER_CONTACT (nie czasu przebiegu)")
    void returnIsPinnedToTheOriginalSince() {
        service.onMobileCallEnded(TENANT, AGENT);
        clock.advance(Duration.ofSeconds(500));

        service.returnDue(100);

        ArgumentCaptor<Instant> since = ArgumentCaptor.forClass(Instant.class);
        verify(userService).returnFromAfterContact(eq(AGENT), eq(TENANT), since.capture(), any());
        assertThat(since.getValue()).isEqualTo(T0);
    }
}
