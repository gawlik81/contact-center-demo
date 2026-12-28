package com.contactcenter.domain.routing;

import com.contactcenter.domain.mobiledevice.MobileAgentState;
import com.contactcenter.domain.mobiledevice.MobileDeviceService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * BE-358: the single policy point "may a MOBILE agent take this channel". Owner decision 2026-12-28 (question 12): a
 * MOBILE agent gets no EMAIL / social contacts; voice only with a reachable device.
 */
@DisplayName("AgentChannelEligibility (BE-358)")
class AgentChannelEligibilityTest {

    private static final UUID TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID WEB_AGENT = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
    private static final UUID LIVE = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");
    private static final UUID SILENT = UUID.fromString("cccccccc-cccc-cccc-cccc-cccccccccccc");
    private static final UUID NO_DEVICE = UUID.fromString("dddddddd-dddd-dddd-dddd-dddddddddddd");

    private final MobileDeviceService devices = mock(MobileDeviceService.class);
    private final io.micrometer.core.instrument.simple.SimpleMeterRegistry meters =
            new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
    private final AgentChannelEligibility eligibility = new AgentChannelEligibility(devices, meters);

    private void states() {
        when(devices.findMobileAgentStates(any(), any())).thenReturn(Map.of(
                LIVE, new MobileAgentState(LIVE, true, true),
                SILENT, new MobileAgentState(SILENT, true, false),
                NO_DEVICE, new MobileAgentState(NO_DEVICE, false, false)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"EMAIL", "SOCIAL", "SOCIAL_FACEBOOK", "SOCIAL_WHATSAPP", "SOCIAL_INSTAGRAM"})
    @DisplayName("EMAIL / social: kazdy agent MOBILE odrzucony (takze z zywym telefonem), agent WEB nie")
    void asyncNeverForMobileAgents(String channel) {
        states();

        Set<UUID> out = eligibility.ineligibleAmong(TENANT, channel, List.of(WEB_AGENT, LIVE, SILENT, NO_DEVICE), null);

        assertThat(out).containsExactlyInAnyOrder(LIVE, SILENT, NO_DEVICE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"PHONE", "VOICE"})
    @DisplayName("glos: pominiety agent MOBILE bez zywego urzadzenia i z nieswiezym; zywy i WEB przechodza")
    void voiceNeedsReachableDevice(String channel) {
        states();

        Set<UUID> out = eligibility.ineligibleAmong(TENANT, channel, List.of(WEB_AGENT, LIVE, SILENT, NO_DEVICE), null);

        assertThat(out).containsExactlyInAnyOrder(SILENT, NO_DEVICE);
    }

    @Test
    @DisplayName("polityka czysta: brak stanu mobilnego = bez ograniczenia")
    void policyIsPure() {
        assertThat(AgentChannelEligibility.canTake("EMAIL", null)).isTrue();
        assertThat(AgentChannelEligibility.canTake("PHONE", null)).isTrue();
        assertThat(AgentChannelEligibility.canTake("EMAIL", new MobileAgentState(LIVE, true, true))).isFalse();
        assertThat(AgentChannelEligibility.canTake("PHONE", new MobileAgentState(LIVE, true, true))).isTrue();
        assertThat(AgentChannelEligibility.canTake("PHONE", new MobileAgentState(LIVE, true, false))).isFalse();
    }

    @Test
    @DisplayName("blad odczytu, glos: fail-open (nikt nie jest odrzucony), wyjatek nie wycieka")
    void readFailureIsFailOpenForVoice() {
        when(devices.findMobileAgentStates(any(), any())).thenThrow(new IllegalStateException("db"));

        assertThat(eligibility.ineligibleAmong(TENANT, "PHONE", List.of(LIVE, WEB_AGENT), null)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"EMAIL", "SOCIAL_FACEBOOK"})
    @DisplayName("blad odczytu stanow, EMAIL/social: fallback - odrzuceni tylko agenci kanalu MOBILE, agent WEB nadal dostaje")
    void statesFailureFallsBackToMobileChannelAgents(String channel) {
        when(devices.findMobileAgentStates(any(), any())).thenThrow(new IllegalStateException("sql"));
        when(devices.findMobileChannelUserIds(any(), any())).thenReturn(Set.of(LIVE, NO_DEVICE));

        assertThat(eligibility.ineligibleAmong(TENANT, channel, List.of(WEB_AGENT, LIVE, SILENT, NO_DEVICE), null))
                .containsExactlyInAnyOrder(LIVE, NO_DEVICE);
        assertThat(meters.counter(AgentChannelEligibility.METRIC_READ_FAILURES, "scope", "states").count())
                .isEqualTo(1.0);
    }

    @ParameterizedTest
    @ValueSource(strings = {"EMAIL", "SOCIAL_FACEBOOK"})
    @DisplayName("oba odczyty nieudane, EMAIL/social: fail-closed - wszyscy kandydaci odrzuceni, licznik fallback")
    void bothReadsFailIsFailClosedForAsync(String channel) {
        when(devices.findMobileAgentStates(any(), any())).thenThrow(new IllegalStateException("db"));
        when(devices.findMobileChannelUserIds(any(), any())).thenThrow(new IllegalStateException("db"));

        assertThat(eligibility.ineligibleAmong(TENANT, channel, List.of(LIVE, WEB_AGENT), null))
                .containsExactlyInAnyOrder(LIVE, WEB_AGENT);
        assertThat(meters.counter(AgentChannelEligibility.METRIC_READ_FAILURES, "scope", "fallback").count())
                .isEqualTo(1.0);
    }

    @Test
    @DisplayName("PHONE: oba odczyty nieudane = nadal fail-open, fallback nie jest nawet pytany")
    void phoneStaysFailOpenWhenBothFail() {
        when(devices.findMobileAgentStates(any(), any())).thenThrow(new IllegalStateException("db"));
        when(devices.findMobileChannelUserIds(any(), any())).thenThrow(new IllegalStateException("db"));

        assertThat(eligibility.ineligibleAmong(TENANT, "PHONE", List.of(LIVE, WEB_AGENT), null)).isEmpty();
        verify(devices, org.mockito.Mockito.never()).findMobileChannelUserIds(any(), any());
    }

    @Test
    @DisplayName("blad zapamietany w przebiegu: po jednym zapytaniu stanow i fallbacku, jeden licznik, ten sam werdykt")
    void failuresAreMemoisedPerPass() {
        when(devices.findMobileAgentStates(any(), any())).thenThrow(new IllegalStateException("sql"));
        when(devices.findMobileChannelUserIds(any(), any())).thenReturn(Set.of(LIVE));
        VoiceLoadSnapshot snapshot = new VoiceLoadSnapshot();

        for (int i = 0; i < 3; i++) {
            assertThat(eligibility.ineligibleAmong(TENANT, "EMAIL", List.of(LIVE, WEB_AGENT), snapshot))
                    .containsExactly(LIVE);
        }
        assertThat(eligibility.ineligibleAmong(TENANT, "PHONE", List.of(LIVE), snapshot)).isEmpty();

        verify(devices, times(1)).findMobileAgentStates(any(), any());
        verify(devices, times(1)).findMobileChannelUserIds(any(), any());
        assertThat(meters.counter(AgentChannelEligibility.METRIC_READ_FAILURES, "scope", "states").count())
                .isEqualTo(1.0);
    }

    @Test
    @DisplayName("oba bledy zapamietane w przebiegu: kolejne kontakty nie odpytuja bazy ani nie loguja ponownie")
    void bothFailuresMemoisedPerPass() {
        when(devices.findMobileAgentStates(any(), any())).thenThrow(new IllegalStateException("db"));
        when(devices.findMobileChannelUserIds(any(), any())).thenThrow(new IllegalStateException("db"));
        VoiceLoadSnapshot snapshot = new VoiceLoadSnapshot();

        for (int i = 0; i < 3; i++) {
            assertThat(eligibility.ineligibleAmong(TENANT, "EMAIL", List.of(LIVE, WEB_AGENT), snapshot))
                    .containsExactlyInAnyOrder(LIVE, WEB_AGENT);
        }

        verify(devices, times(1)).findMobileAgentStates(any(), any());
        verify(devices, times(1)).findMobileChannelUserIds(any(), any());
        assertThat(meters.counter(AgentChannelEligibility.METRIC_READ_FAILURES, "scope", "fallback").count())
                .isEqualTo(1.0);
    }

    @Test
    @DisplayName("snapshot przebiegu: ci sami kandydaci = jedno zapytanie, nowy kandydat dopytywany osobno")
    void memoisedPerPass() {
        states();
        VoiceLoadSnapshot snapshot = new VoiceLoadSnapshot();

        eligibility.ineligibleAmong(TENANT, "PHONE", List.of(LIVE, SILENT), snapshot);
        eligibility.ineligibleAmong(TENANT, "PHONE", List.of(LIVE, SILENT), snapshot);
        eligibility.ineligibleAmong(TENANT, "EMAIL", List.of(LIVE), snapshot);
        eligibility.ineligibleAmong(TENANT, "PHONE", List.of(LIVE, NO_DEVICE), snapshot);

        verify(devices, times(2)).findMobileAgentStates(any(), any());
        assertThat(snapshot.mobileProbeCount()).isEqualTo(2);
    }
}
