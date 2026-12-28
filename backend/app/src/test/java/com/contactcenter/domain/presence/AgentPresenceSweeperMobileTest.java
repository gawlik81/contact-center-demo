package com.contactcenter.domain.presence;

import com.contactcenter.domain.contact.ContactService;
import com.contactcenter.domain.mobiledevice.MobileAgentState;
import com.contactcenter.domain.mobiledevice.MobileDeviceService;
import com.contactcenter.domain.presence.AgentPresenceRegistry.AgentRef;
import com.contactcenter.domain.presence.AgentPresenceRegistry.Presence;
import com.contactcenter.domain.user.AgentPresenceCandidate;
import com.contactcenter.domain.user.AppUser.UserStatus;
import com.contactcenter.domain.user.UserService;
import com.contactcenter.security.TenantContext;
import com.contactcenter.support.MutableClock;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * BE-358: presence of agents on the MOBILE voice channel (no WebSocket). The device state (live + fresh within the
 * tenant limit) comes from {@link MobileDeviceService#findMobileAgentStates}, computed in SQL, so here it is stubbed;
 * the real SQL, the tenant limit and RLS without a {@code TenantContext} are covered by
 * {@code MobilePresenceIntegrationTest}.
 */
@DisplayName("AgentPresenceSweeper - agent mobilny bez WebSocketu (BE-358)")
class AgentPresenceSweeperMobileTest {

    private final UserService userService = mock(UserService.class);
    private final ContactService contactService = mock(ContactService.class);
    private final AgentPresenceRegistry registry = mock(AgentPresenceRegistry.class);
    private final MobileDeviceService mobileDevices = mock(MobileDeviceService.class);
    private final AgentPresenceProperties props = new AgentPresenceProperties();
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-28T12:00:00Z"));
    private final Map<AgentRef, Presence> presences = new HashMap<>();
    private final UUID tenant = UUID.randomUUID();
    private AgentPresenceSweeper sweeper;
    private boolean contextSetDuringRead;

    @BeforeEach
    void setUp() {
        sweeper = new AgentPresenceSweeper(userService, contactService, registry, mobileDevices, props, meters, clock);
        Instant epoch = clock.instant().minus(Duration.ofDays(1));
        when(registry.ensureEpoch()).thenReturn(epoch);
        when(registry.snapshots(any())).thenAnswer(inv -> {
            Map<AgentRef, Presence> result = new HashMap<>();
            for (AgentRef ref : inv.<java.util.Collection<AgentRef>>getArgument(0)) {
                result.put(ref, presences.getOrDefault(ref, new Presence(false, null)));
            }
            return result;
        });
        when(registry.snapshot(any(), any())).thenAnswer(inv ->
                presences.getOrDefault(new AgentRef(inv.getArgument(0), inv.getArgument(1)), new Presence(false, null)));
        when(userService.markOfflineOnPresenceTimeout(any(), any(), any())).thenReturn(true);
    }

    private AgentPresenceCandidate agent(UserStatus status) {
        AgentPresenceCandidate a = new AgentPresenceCandidate(UUID.randomUUID(), tenant, status,
                clock.instant().minus(Duration.ofHours(20)), null);
        when(userService.findPresenceTrackedAgents()).thenReturn(List.of(a));
        return a;
    }

    private void mobileState(AgentPresenceCandidate a, boolean live, boolean fresh) {
        when(mobileDevices.findMobileAgentStates(eq(tenant), any())).thenAnswer(inv -> {
            contextSetDuringRead = TenantContext.isSet();
            return Map.of(a.id(), new MobileAgentState(a.id(), live, fresh));
        });
    }

    @Test
    @DisplayName("agent mobilny ze swiezym urzadzeniem, bez WS od godzin: nie jest przelaczany (app w tle)")
    void freshDeviceKeepsAgentPresentWithoutWebSocket() {
        AgentPresenceCandidate a = agent(UserStatus.AVAILABLE);
        mobileState(a, true, true);
        clock.advance(Duration.ofHours(5));

        assertThat(sweeper.sweep()).isZero();

        verify(userService, never()).markOfflineOnPresenceTimeout(any(), any(), any());
        assertThat(contextSetDuringRead).as("odczyt urzadzen bez TenantContext (serwis ustawia RLS sam)").isFalse();
        assertThat(TenantContext.isSet()).isFalse();
    }

    @Test
    @DisplayName("AFTER_CONTACT i BREAK tez chronione swiezym urzadzeniem")
    void afterContactAndBreakProtected() {
        for (UserStatus s : List.of(UserStatus.AFTER_CONTACT, UserStatus.BREAK)) {
            AgentPresenceCandidate a = agent(s);
            mobileState(a, true, true);
            assertThat(sweeper.sweep()).as(s.name()).isZero();
        }
    }

    @Test
    @DisplayName("limit ciszy minal (urzadzenie zywe, nieswieze): OFFLINE, przyczyna MOBILE_SILENCE")
    void staleDeviceSwitchesOffline() {
        AgentPresenceCandidate a = agent(UserStatus.AVAILABLE);
        mobileState(a, true, false);
        clock.advance(Duration.ofMinutes(5));

        assertThat(sweeper.sweep()).isEqualTo(1);

        verify(userService).markOfflineOnPresenceTimeout(a.id(), tenant, UserStatus.AVAILABLE);
        assertThat(meters.counter(AgentPresenceSweeper.METRIC_AUTO_OFFLINE, "reason",
                AgentPresenceSweeper.CAUSE_MOBILE_SILENCE).count()).isEqualTo(1.0);
    }

    @Test
    @DisplayName("urzadzenie uniewaznione / brak urzadzenia (kanal MOBILE bez zywego telefonu): zwykla regula WEB")
    void noLiveDeviceFallsBackToWebRule() {
        AgentPresenceCandidate a = agent(UserStatus.AVAILABLE);
        mobileState(a, false, false);
        clock.advance(Duration.ofSeconds(100));

        assertThat(sweeper.sweep()).isEqualTo(1);
    }

    @Test
    @DisplayName("web otwarty i telefon ciszy: obecny (WS liczy sie sam); WS zamkniety i telefon swiezy: obecny")
    void eitherSideKeepsAgentPresent() {
        AgentPresenceCandidate a = agent(UserStatus.AVAILABLE);
        presences.put(new AgentRef(tenant, a.id()), new Presence(true, clock.instant()));
        mobileState(a, true, false);
        assertThat(sweeper.sweep()).as("web open, phone silent").isZero();
        // the phone is not even asked about an agent that is connected over WebSocket
        verify(mobileDevices, never()).findMobileAgentStates(any(), any());

        presences.clear();
        mobileState(a, true, true);
        assertThat(sweeper.sweep()).as("web closed, phone fresh").isZero();
    }

    @Test
    @DisplayName("obecny web + wszystko cicho: dopiero gdy OBA wygasly agent idzie OFFLINE")
    void offlineOnlyWhenBothGone() {
        AgentPresenceCandidate a = agent(UserStatus.AVAILABLE);
        mobileState(a, true, true);
        assertThat(sweeper.sweep()).isZero();
        mobileState(a, true, false);
        clock.advance(Duration.ofSeconds(100));
        assertThat(sweeper.sweep()).isEqualTo(1);
    }

    @Test
    @DisplayName("BUSY bez rozmowy: regula BE-210 (osierocony BUSY), swieze urzadzenie go nie chroni; z rozmowa nietkniety")
    void busyKeepsBe210Rule() {
        AgentPresenceCandidate a = agent(UserStatus.BUSY);
        mobileState(a, true, true);
        clock.advance(Duration.ofMinutes(11));
        when(contactService.hasActivePhoneContact(tenant, a.id())).thenReturn(true);
        assertThat(sweeper.sweep()).as("call in progress").isZero();

        when(contactService.hasActivePhoneContact(tenant, a.id())).thenReturn(false);
        assertThat(sweeper.sweep()).as("orphaned BUSY").isEqualTo(1);
    }

    private AgentPresenceCandidate agentOf(UserStatus status) {
        return new AgentPresenceCandidate(UUID.randomUUID(), tenant, status,
                clock.instant().minus(Duration.ofHours(20)), null);
    }

    @Test
    @DisplayName("blad odczytu urzadzen tenanta: agent WEB nadal idzie OFFLINE (BE-210), agent MOBILE pominiety, licznik bledu")
    void deviceReadFailureSkipsOnlyMobileAgents() {
        AgentPresenceCandidate web = agentOf(UserStatus.AVAILABLE);
        AgentPresenceCandidate mobile = agentOf(UserStatus.AVAILABLE);
        when(userService.findPresenceTrackedAgents()).thenReturn(List.of(web, mobile));
        when(mobileDevices.findMobileAgentStates(eq(tenant), any())).thenThrow(new IllegalStateException("sql"));
        when(mobileDevices.findMobileChannelUserIds(eq(tenant), any())).thenReturn(java.util.Set.of(mobile.id()));
        clock.advance(Duration.ofSeconds(100));

        assertThat(sweeper.sweep()).isEqualTo(1);

        verify(userService).markOfflineOnPresenceTimeout(web.id(), tenant, UserStatus.AVAILABLE);
        verify(userService, never()).markOfflineOnPresenceTimeout(eq(mobile.id()), any(), any());
        assertThat(meters.counter(AgentPresenceSweeper.METRIC_MOBILE_READ_FAILURE, "scope", "states").count())
                .isEqualTo(1.0);
    }

    @Test
    @DisplayName("blad odczytu urzadzen i fallbacku: pominieci niepolaczeni agenci tenanta, BUSY bez zmian, licznik fallback")
    void fallbackFailureSkipsUnconnectedOnly() {
        AgentPresenceCandidate web = agentOf(UserStatus.AVAILABLE);
        AgentPresenceCandidate busy = agentOf(UserStatus.BUSY);
        when(userService.findPresenceTrackedAgents()).thenReturn(List.of(web, busy));
        when(mobileDevices.findMobileAgentStates(eq(tenant), any())).thenThrow(new IllegalStateException("db"));
        when(mobileDevices.findMobileChannelUserIds(eq(tenant), any())).thenThrow(new IllegalStateException("db"));
        clock.advance(Duration.ofMinutes(11));

        assertThat(sweeper.sweep()).as("only the orphaned BUSY agent is switched").isEqualTo(1);

        verify(userService, never()).markOfflineOnPresenceTimeout(eq(web.id()), any(), any());
        verify(userService).markOfflineOnPresenceTimeout(busy.id(), tenant, UserStatus.BUSY);
        assertThat(meters.counter(AgentPresenceSweeper.METRIC_MOBILE_READ_FAILURE, "scope", "fallback").count())
                .isEqualTo(1.0);
    }

    @Test
    @DisplayName("wyscig: heartbeat po odczycie wsadowym, przed zapisem - ponowny odczyt widzi swieze urzadzenie, brak OFFLINE")
    void heartbeatBetweenReadAndWriteWins() {
        AgentPresenceCandidate a = agent(UserStatus.AVAILABLE);
        when(mobileDevices.findMobileAgentStates(eq(tenant), any()))
                .thenReturn(Map.of(a.id(), new MobileAgentState(a.id(), true, false)))   // batch read: stale
                .thenReturn(Map.of(a.id(), new MobileAgentState(a.id(), true, true)));   // re-read: heartbeat landed
        clock.advance(Duration.ofSeconds(100));

        assertThat(sweeper.sweep()).isZero();

        verify(userService, never()).markOfflineOnPresenceTimeout(any(), any(), any());
        verify(mobileDevices, times(2)).findMobileAgentStates(eq(tenant), any());
    }

    @Test
    @DisplayName("wyscig: ponowny odczyt nieudany - agent nie jest przelaczany (bezpieczny kierunek), licznik recheck")
    void recheckFailureDoesNotSwitch() {
        AgentPresenceCandidate a = agent(UserStatus.AVAILABLE);
        when(mobileDevices.findMobileAgentStates(eq(tenant), any()))
                .thenReturn(Map.of(a.id(), new MobileAgentState(a.id(), true, false)))
                .thenThrow(new IllegalStateException("db"));
        clock.advance(Duration.ofSeconds(100));

        assertThat(sweeper.sweep()).isZero();

        verify(userService, never()).markOfflineOnPresenceTimeout(any(), any(), any());
        assertThat(meters.counter(AgentPresenceSweeper.METRIC_MOBILE_READ_FAILURE, "scope", "recheck").count())
                .isEqualTo(1.0);
    }

    @Test
    @DisplayName("urzadzenie uniewaznione/martwe i brak weba: OFFLINE z przyczyna MOBILE_DEVICE_GONE (nie MOBILE_SILENCE)")
    void deviceGoneHasItsOwnCause() {
        AgentPresenceCandidate a = agent(UserStatus.AVAILABLE);
        mobileState(a, false, false);
        clock.advance(Duration.ofSeconds(100));

        assertThat(sweeper.sweep()).isEqualTo(1);

        assertThat(meters.counter(AgentPresenceSweeper.METRIC_AUTO_OFFLINE, "reason",
                AgentPresenceSweeper.CAUSE_MOBILE_DEVICE_GONE).count()).isEqualTo(1.0);
        assertThat(meters.counter(AgentPresenceSweeper.METRIC_AUTO_OFFLINE, "reason",
                AgentPresenceSweeper.CAUSE_MOBILE_SILENCE).count()).isZero();
    }

    @Test
    @DisplayName("agent WEB (bez stanu mobilnego) i karencje BE-210 bez zmian: OFFLINE po grace, nie wczesniej")
    void webAgentsGraceUnchanged() {
        AgentPresenceCandidate a = agent(UserStatus.AVAILABLE);
        when(mobileDevices.findMobileAgentStates(eq(tenant), any())).thenReturn(Map.of());
        presences.put(new AgentRef(tenant, a.id()), new Presence(false, clock.instant()));

        clock.advance(Duration.ofSeconds(80));
        assertThat(sweeper.sweep()).isZero();
        clock.advance(Duration.ofSeconds(11));
        assertThat(sweeper.sweep()).isEqualTo(1);
        verify(userService, times(1)).markOfflineOnPresenceTimeout(any(), any(), any());
    }
}
